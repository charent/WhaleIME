// 小鲸鱼 IME 原生层入口（JNI）
//
// 对应 Kotlin: com.whale.ime.rime.Rime 的 external 方法。
// 包名是 ABI：Java_com_whale_ime_rime_Rime_* 与 FindClass("com/whale/ime/rime/*")
// 必须与 ime-core 的 com/whale/ime/rime 包一一对应，改任一边都要重编。
//
// ## 设计约束（升级引擎时唯一要守住的一条）
//
// 本文件**只** include `rime_api.h`，只调用 `rime_get_api()` 返回的函数表，
// 不 include、也不引用任何 `rime/*.h` 里的内部 C++ 类（Context / Service / Menu / Table ...）。
// 这样升级 librime 时这里只需逐个核对函数签名，不必跟进内部实现。
//
// 唯一仍绑内部 C++ 的地方是 associate_rear.cpp（联想词，上游没有对应 C API），
// 已在该文件头标明。
//
// ## Kotlin 侧实现的逻辑
//
// - 组合串局部替换：`Rime.replaceKey`，底层只用 `get_input` / `set_input` 两个直通方法；
// - 键名 → 键码：常量 `RimeKeycode`；
// - 翻页与候选下标：走 `candidate_list_from_index` / `candidate_list_next` 全量列表，
//   索引即全局下标，分页完全由 Kotlin 侧（RimeEngine）负责。

#include <jni.h>

#include <string>
#include <vector>

#include <android/log.h>

#include "rime_api.h"

#include "associate_rear.h"
#include "utf8.h"

// 诊断日志：JNI 边界上的关键返回值（引擎是否起来、按键是否被吃）。
// librime 自身的日志（1.19.2 起为内建日志门面，ENABLE_LOGGING=ON）通过
// set_log_handler 接管到 logcat，见 InstallLogHandler()。
#define YLOG(...) __android_log_print(ANDROID_LOG_INFO, "WhaleRime", __VA_ARGS__)

// 静态链接 librime.a 时，插件（octagram 语法模型）靠目标文件里的 constructor 自注册，
// 但链接器不会为「只有 constructor」的归档成员做抽取——不引用它就是被静默丢掉
// （实测：不写这一行，libwhaleime.so 里没有 rime_register_module_octagram）。
// 显式引用 require 函数强制把该目标文件拉进来；librime 的 kDefaultModules 已含
// "octagram"（merged 插件经 RIME_EXTRA_MODULES 注入），initialize 时会自动加载。
// 注意：RIME_REGISTER_MODULE 宏在 grammar_module.cc 里按普通 C++ 展开，
// 符号是 mangled 的（_Z28rime_require_module_octagramv），这里不能声明成 extern "C"。
void rime_require_module_octagram();

namespace {

RimeApi* g_api = nullptr;
RimeSessionId g_session = 0;

inline RimeApi* Api() {
  return g_api;
}

// 函数表是自版本化的：更早的 librime 可能没有某些成员，用前先判断存在性
#define WHALE_HAS_API(func) \
  (Api() != nullptr && RIME_STRUCT_HAS_MEMBER(*Api(), Api()->func) && Api()->func)

// librime 日志路由到 logcat（tag: librime），避免内建 sink 往用户目录写 *.log。
// 级别与 Android 日志优先级一一对应；file:line 拼进前缀保留定位信息。
void RimeLogToLogcat(void* /*user_data*/,
                     RimeLogLevel level,
                     const char* file,
                     int line,
                     const char* message) {
  int priority = ANDROID_LOG_INFO;
  switch (level) {
    case RIME_LOG_INFO: priority = ANDROID_LOG_INFO; break;
    case RIME_LOG_WARNING: priority = ANDROID_LOG_WARN; break;
    case RIME_LOG_ERROR: priority = ANDROID_LOG_ERROR; break;
    case RIME_LOG_FATAL: priority = ANDROID_LOG_FATAL; break;
  }
  const char* base = file ? file : "";
  for (const char* p = base; *p; ++p) {
    if (*p == '/' || *p == '\\') base = p + 1;
  }
  __android_log_print(priority, "librime", "%s:%d %s", base, line,
                      message ? message : "");
}

void InstallLogHandler() {
  if (WHALE_HAS_API(set_log_handler)) {
    Api()->set_log_handler(&RimeLogToLogcat, nullptr);
  }
}

struct JavaRefs {
  jclass candidate_item = nullptr;
  jmethodID candidate_item_ctor = nullptr;
  jclass composition = nullptr;
  jmethodID composition_ctor = nullptr;
  jclass menu = nullptr;
  jmethodID menu_ctor = nullptr;
  jclass context = nullptr;
  jmethodID context_ctor = nullptr;
  jclass status = nullptr;
  jmethodID status_ctor = nullptr;
  jclass commit = nullptr;
  jmethodID commit_ctor = nullptr;
  jclass candidate_preview = nullptr;
  jmethodID candidate_preview_ctor = nullptr;
};

JavaRefs g_refs;

void EnsureRefs(JNIEnv* env) {
  if (g_refs.candidate_item != nullptr) return;

  // 必须转成全局引用：局部引用在本次 JNI 调用返回后即失效
  auto load = [env](const char* name) -> jclass {
    jclass local = env->FindClass(name);
    if (local == nullptr) return nullptr;
    auto global = static_cast<jclass>(env->NewGlobalRef(local));
    env->DeleteLocalRef(local);
    return global;
  };

  g_refs.candidate_item = load("com/whale/ime/rime/CandidateListItem");
  // data class CandidateListItem(var comment: String, var text: String)
  g_refs.candidate_item_ctor = env->GetMethodID(
      g_refs.candidate_item, "<init>", "(Ljava/lang/String;Ljava/lang/String;)V");

  g_refs.composition = load("com/whale/ime/rime/RimeComposition");
  // (length, cursorPos, selStart, selEnd, preedit)
  g_refs.composition_ctor = env->GetMethodID(
      g_refs.composition, "<init>", "(IIIILjava/lang/String;)V");

  g_refs.menu = load("com/whale/ime/rime/RimeMenu");
  // (pageSize, pageNo, isLastPage, highlightedCandidateIndex, numCandidates)
  g_refs.menu_ctor = env->GetMethodID(g_refs.menu, "<init>", "(IIZII)V");

  g_refs.context = load("com/whale/ime/rime/RimeContext");
  // (composition, menu, commitTextPreview, selectLabels)
  g_refs.context_ctor = env->GetMethodID(
      g_refs.context, "<init>",
      "(Lcom/whale/ime/rime/RimeComposition;"
      "Lcom/whale/ime/rime/RimeMenu;"
      "Ljava/lang/String;[Ljava/lang/String;)V");

  g_refs.status = load("com/whale/ime/rime/RimeStatus");
  // (schemaId, schemaName, isDisable, isComposing, isAsciiMode, isFullShape,
  //  isSimplified, isTraditional, isAsciiPunch)
  g_refs.status_ctor = env->GetMethodID(
      g_refs.status, "<init>",
      "(Ljava/lang/String;Ljava/lang/String;ZZZZZZZ)V");

  g_refs.commit = load("com/whale/ime/rime/RimeCommit");
  g_refs.commit_ctor =
      env->GetMethodID(g_refs.commit, "<init>", "(Ljava/lang/String;)V");

  g_refs.candidate_preview = load("com/whale/ime/rime/RimeCandidatePreview");
  // (before, selected, after)
  g_refs.candidate_preview_ctor = env->GetMethodID(
      g_refs.candidate_preview, "<init>",
      "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V");
}

jobject MakeCandidateItem(JNIEnv* env, const RimeCandidate& c) {
  jstring text = whale::NewJString(env, c.text);
  jstring comment = whale::NewJString(env, c.comment);
  jobject item = env->NewObject(g_refs.candidate_item, g_refs.candidate_item_ctor,
                                comment, text);
  env->DeleteLocalRef(text);
  env->DeleteLocalRef(comment);
  return item;
}

jobject MakeComposition(JNIEnv* env, const RimeComposition& comp) {
  jstring preedit = whale::NewJString(env, comp.preedit);
  jobject obj = env->NewObject(g_refs.composition, g_refs.composition_ctor,
                               comp.length, comp.cursor_pos, comp.sel_start,
                               comp.sel_end, preedit);
  env->DeleteLocalRef(preedit);
  return obj;
}

// 候选数组不再编组：候选统一由 getRimeCandidates 走 candidate_list_* 提供，
// 这里只保留分页元信息，避免每次按键都把整页候选复制进 Java 堆。
jobject MakeMenu(JNIEnv* env, const RimeMenu& menu) {
  return env->NewObject(g_refs.menu, g_refs.menu_ctor, menu.page_size,
                        menu.page_no, static_cast<jboolean>(menu.is_last_page),
                        menu.highlighted_candidate_index, menu.num_candidates);
}

jobject MakeContext(JNIEnv* env, const RimeContext& ctx) {
  jobject composition = MakeComposition(env, ctx.composition);
  jobject menu = MakeMenu(env, ctx.menu);

  // select_labels 是以 nullptr 结尾的 char**
  std::vector<jstring> labels;
  if (ctx.select_labels != nullptr) {
    for (char** p = ctx.select_labels; *p != nullptr; ++p) {
      labels.push_back(whale::NewJString(env, *p));
    }
  }
  jclass string_class = env->FindClass("java/lang/String");
  jobjectArray label_array =
      env->NewObjectArray(static_cast<jsize>(labels.size()), string_class, nullptr);
  for (jsize i = 0; i < static_cast<jsize>(labels.size()); ++i) {
    env->SetObjectArrayElement(label_array, i, labels[i]);
    env->DeleteLocalRef(labels[i]);
  }
  env->DeleteLocalRef(string_class);

  jstring preview = whale::NewJString(env, ctx.commit_text_preview);
  jobject obj = env->NewObject(g_refs.context, g_refs.context_ctor, composition,
                               menu, preview, label_array);
  env->DeleteLocalRef(composition);
  env->DeleteLocalRef(menu);
  env->DeleteLocalRef(preview);
  env->DeleteLocalRef(label_array);
  return obj;
}

jobject MakeStatus(JNIEnv* env, const RimeStatus& s) {
  jstring schema_id = whale::NewJString(env, s.schema_id);
  jstring schema_name = whale::NewJString(env, s.schema_name);
  // 注意 Kotlin 字段名是 isDisable（单数），对应 rime 的 is_disabled
  jobject obj = env->NewObject(
      g_refs.status, g_refs.status_ctor, schema_id, schema_name,
      static_cast<jboolean>(s.is_disabled != 0),
      static_cast<jboolean>(s.is_composing != 0),
      static_cast<jboolean>(s.is_ascii_mode != 0),
      static_cast<jboolean>(s.is_full_shape != 0),
      static_cast<jboolean>(s.is_simplified != 0),
      static_cast<jboolean>(s.is_traditional != 0),
      static_cast<jboolean>(s.is_ascii_punct != 0));
  env->DeleteLocalRef(schema_id);
  env->DeleteLocalRef(schema_name);
  return obj;
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* /*vm*/, void* /*reserved*/) {
  // 1.12 起 C API 全部挂在函数表上
  g_api = rime_get_api();
  // 见文件头：强制链接 octagram 插件（否则静态库抽取不到，模块注册不上）
  rime_require_module_octagram();
  return JNI_VERSION_1_6;
}

// ---------------------------------------------------------------------------
// 生命周期
// ---------------------------------------------------------------------------

extern "C" JNIEXPORT void JNICALL
Java_com_whale_ime_rime_Rime_startupRime(JNIEnv* env, jclass, jobject,
                                                 jstring shared_dir,
                                                 jstring user_dir,
                                                 jboolean full_check) {
  if (Api() == nullptr) g_api = rime_get_api();
  if (Api() == nullptr) {
    YLOG("startup: rime_get_api() returned null");
    return;
  }

  const std::string shared = whale::JStringToUtf8(env, shared_dir);
  const std::string user = whale::JStringToUtf8(env, user_dir);
  YLOG("startup: shared=%s user=%s full_check=%d", shared.c_str(), user.c_str(),
       full_check ? 1 : 0);

  RIME_STRUCT(RimeTraits, traits);
  traits.shared_data_dir = shared.c_str();
  traits.user_data_dir = user.c_str();
  traits.log_dir = user.c_str();
  traits.distribution_name = "WhaleIME";
  traits.distribution_code_name = "rime.whale";
  traits.distribution_version = "1.19.2";
  traits.app_name = "rime.whale";
  // 预编译词典仍在 <shared>/build，与默认值一致，这里显式写出来便于排查
  // 注意：c_str() 的生命周期必须覆盖 initialize 调用
  const std::string prebuilt = shared + "/build";
  traits.prebuilt_data_dir = prebuilt.c_str();

  // 先接管日志再 setup/initialize，避免内建 sink 在 log_dir 落盘
  InstallLogHandler();

  Api()->setup(&traits);
  Api()->initialize(&traits);

  // 联想词要自己打开 <shared>/build/pinyin.table.bin
  whale::AssociateRear::SetSharedDataDir(shared);

  if (full_check) {
    Api()->start_maintenance(True);
    Api()->join_maintenance_thread();
  }
  g_session = Api()->create_session();
  YLOG("startup: session=%lu", static_cast<unsigned long>(g_session));
}

extern "C" JNIEXPORT void JNICALL
Java_com_whale_ime_rime_Rime_exitRime(JNIEnv*, jclass) {
  if (Api() == nullptr) return;
  if (g_session != 0) {
    Api()->destroy_session(g_session);
    g_session = 0;
  }
  Api()->finalize();
}

// 触发一次全量维护（重部署 user 目录里的 *.custom.yaml 等改动）并等待完成。
// 只重编有改动的 schema：词典源未变时不会重编 112MB 词库，代价是秒级。
// 调用方负责在子线程执行，结束后自行重选 schema 使新配置生效。
extern "C" JNIEXPORT jboolean JNICALL
Java_com_whale_ime_rime_Rime_redeployRime(JNIEnv*, jclass) {
  if (Api() == nullptr || g_session == 0) return JNI_FALSE;
  Api()->start_maintenance(True);
  Api()->join_maintenance_thread();
  return JNI_TRUE;
}

// ---------------------------------------------------------------------------
// 按键与组合串
// ---------------------------------------------------------------------------

extern "C" JNIEXPORT jboolean JNICALL
Java_com_whale_ime_rime_Rime_processRimeKey(JNIEnv*, jclass, jint keycode,
                                                    jint mask) {
  if (g_session == 0 || Api() == nullptr) {
    YLOG("processKey: no session (session=%lu keycode=%d)",
         static_cast<unsigned long>(g_session), keycode);
    return JNI_FALSE;
  }
  Bool ok = Api()->process_key(g_session, keycode, mask);
  // 正常按键不写日志（每次按键都打会拖慢输入）；只在引擎「没接住」时留一条线索
  if (ok != True) {
    YLOG("processKey unhandled: keycode=%d mask=%d", keycode, mask);
  }
  return ok == True ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_whale_ime_rime_Rime_getRimeInput(JNIEnv* env, jclass) {
  if (g_session == 0 || !WHALE_HAS_API(get_input)) {
    return whale::NewJString(env, "");
  }
  const char* input = Api()->get_input(g_session);
  return whale::NewJString(env, input);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_whale_ime_rime_Rime_setRimeInput(JNIEnv* env, jclass,
                                                  jstring input) {
  if (g_session == 0 || !WHALE_HAS_API(set_input)) return JNI_FALSE;
  // set_input 内部就是「赋值 + 光标移到末尾 + update_notifier」
  const std::string text = whale::JStringToUtf8(env, input);
  return Api()->set_input(g_session, text.c_str()) == True ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_whale_ime_rime_Rime_clearRimeComposition(JNIEnv*, jclass) {
  if (g_session != 0 && Api() != nullptr) Api()->clear_composition(g_session);
}

// ---------------------------------------------------------------------------
// 状态读取
// ---------------------------------------------------------------------------

extern "C" JNIEXPORT jobject JNICALL
Java_com_whale_ime_rime_Rime_getRimeCommit(JNIEnv* env, jclass) {
  if (g_session == 0 || Api() == nullptr) return nullptr;
  RIME_STRUCT(RimeCommit, commit);
  if (Api()->get_commit(g_session, &commit) != True) return nullptr;
  EnsureRefs(env);
  jstring text = whale::NewJString(env, commit.text);
  jobject result = env->NewObject(g_refs.commit, g_refs.commit_ctor, text);
  env->DeleteLocalRef(text);
  Api()->free_commit(&commit);
  return result;
}

// 当前高亮候选的提交预览（1.18.0 get_candidate_preview）：三段式
// before / selected / after，selected 为空时接口返回 False。
// 返回的字符串由 librime 分配，无论构造对象成功与否都必须 free_candidate_preview。
extern "C" JNIEXPORT jobject JNICALL
Java_com_whale_ime_rime_Rime_getRimeCandidatePreview(JNIEnv* env, jclass) {
  if (g_session == 0 || !WHALE_HAS_API(get_candidate_preview) ||
      !WHALE_HAS_API(free_candidate_preview)) {
    return nullptr;
  }
  RIME_STRUCT(RimeCandidatePreview, preview);
  if (Api()->get_candidate_preview(g_session, &preview) != True) return nullptr;
  EnsureRefs(env);
  env->PushLocalFrame(16);
  jstring before = whale::NewJString(env, preview.text_before_selection);
  jstring selected = whale::NewJString(env, preview.selected_text);
  jstring after = whale::NewJString(env, preview.text_after_selection);
  jobject result = env->NewObject(g_refs.candidate_preview,
                                  g_refs.candidate_preview_ctor,
                                  before, selected, after);
  result = env->PopLocalFrame(result);
  Api()->free_candidate_preview(&preview);
  return result;
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_whale_ime_rime_Rime_getRimeContext(JNIEnv* env, jclass) {
  if (g_session == 0 || Api() == nullptr) return nullptr;
  RIME_STRUCT(RimeContext, ctx);
  if (Api()->get_context(g_session, &ctx) != True) return nullptr;
  EnsureRefs(env);
  env->PushLocalFrame(64);
  jobject result = MakeContext(env, ctx);
  result = env->PopLocalFrame(result);
  Api()->free_context(&ctx);
  return result;
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_whale_ime_rime_Rime_getRimeStatus(JNIEnv* env, jclass) {
  if (g_session == 0 || Api() == nullptr) return nullptr;
  RIME_STRUCT(RimeStatus, status);
  if (Api()->get_status(g_session, &status) != True) {
    YLOG("getStatus: failed");
    return nullptr;
  }
  EnsureRefs(env);
  jobject result = MakeStatus(env, status);
  Api()->free_status(&status);
  return result;
}

// ---------------------------------------------------------------------------
// 方案 / 选项 / 候选
// ---------------------------------------------------------------------------

extern "C" JNIEXPORT void JNICALL
Java_com_whale_ime_rime_Rime_setRimeOption(JNIEnv* env, jclass,
                                                   jstring option,
                                                   jboolean value) {
  if (g_session == 0 || Api() == nullptr) return;
  const std::string name = whale::JStringToUtf8(env, option);
  Api()->set_option(g_session, name.c_str(), value == JNI_TRUE ? True : False);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_whale_ime_rime_Rime_getCurrentRimeSchema(JNIEnv* env, jclass) {
  if (g_session == 0 || Api() == nullptr) return whale::NewJString(env, "");
  char schema_id[256] = {0};
  Api()->get_current_schema(g_session, schema_id, sizeof(schema_id));
  return whale::NewJString(env, schema_id);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_whale_ime_rime_Rime_selectRimeSchema(JNIEnv* env, jclass,
                                                      jstring schema_id) {
  if (g_session == 0 || Api() == nullptr) return JNI_FALSE;
  const std::string id = whale::JStringToUtf8(env, schema_id);
  return Api()->select_schema(g_session, id.c_str()) == True ? JNI_TRUE
                                                             : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_whale_ime_rime_Rime_selectRimeCandidate(JNIEnv*, jclass,
                                                         jint index) {
  if (g_session == 0 || Api() == nullptr) return JNI_FALSE;
  // index 是**全局下标**（不是页内偏移），与 getRimeCandidates 返回的顺序一一对应
  return Api()->select_candidate(g_session, static_cast<size_t>(index)) == True
             ? JNI_TRUE
             : JNI_FALSE;
}

// 全量候选列表的一段：从全局下标 offset 起最多取 limit 条。
//
// 用 candidate_list_from_index / candidate_list_next 绕过分页：Menu::GetCandidateAt 会按需
// Prepare(index + 1)，所以取多少就只算多少，不依赖 schema 的 menu/page_size。
// 返回数组的第 i 项对应全局下标 offset + i（候选必然连续）。
extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_whale_ime_rime_Rime_getRimeCandidates(JNIEnv* env, jclass,
                                                        jint offset,
                                                        jint limit) {
  EnsureRefs(env);
  auto empty_array = [env]() -> jobjectArray {
    return env->NewObjectArray(0, g_refs.candidate_item, nullptr);
  };

  if (g_session == 0 || limit <= 0 || offset < 0) return empty_array();
  if (!WHALE_HAS_API(candidate_list_from_index) ||
      !WHALE_HAS_API(candidate_list_next) || !WHALE_HAS_API(candidate_list_end)) {
    return empty_array();
  }

  RimeCandidateListIterator it;
  if (Api()->candidate_list_from_index(g_session, &it, offset) != True) {
    return empty_array();
  }

  // 每个候选要 3 个局部引用（comment/text/对象），预分配够用的容量
  env->PushLocalFrame(64 + limit * 4);
  std::vector<jobject> items;
  items.reserve(static_cast<size_t>(limit));
  while (static_cast<jint>(items.size()) < limit &&
         Api()->candidate_list_next(&it) == True) {
    items.push_back(MakeCandidateItem(env, it.candidate));
  }
  Api()->candidate_list_end(&it);

  jobjectArray result = env->NewObjectArray(static_cast<jsize>(items.size()),
                                            g_refs.candidate_item, nullptr);
  for (jsize i = 0; i < static_cast<jsize>(items.size()); ++i) {
    env->SetObjectArrayElement(result, i, items[static_cast<size_t>(i)]);
  }
  return static_cast<jobjectArray>(env->PopLocalFrame(result));
}

// ---------------------------------------------------------------------------
// 联想词（唯一仍依赖 librime 内部 C++ 的能力，原因见 associate_rear.cpp）
// ---------------------------------------------------------------------------

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_whale_ime_rime_Rime_getRimeAssociateList(JNIEnv* env, jclass,
                                                          jstring key) {
  const std::string text = whale::JStringToUtf8(env, key);
  std::vector<std::string> words;
  whale::AssociateRear rear(g_session);
  rear.GetAssociateWord(text, 50, &words);

  jclass string_class = env->FindClass("java/lang/String");
  jobjectArray result = env->NewObjectArray(static_cast<jsize>(words.size()),
                                            string_class, nullptr);
  for (jsize i = 0; i < static_cast<jsize>(words.size()); ++i) {
    jstring item = whale::NewJString(env, words[i].c_str());
    env->SetObjectArrayElement(result, i, item);
    env->DeleteLocalRef(item);
  }
  env->DeleteLocalRef(string_class);
  return result;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_whale_ime_rime_Rime_selectRimeAssociate(JNIEnv*, jclass,
                                                         jint index) {
  whale::AssociateRear rear(g_session);
  return rear.SelectAssociateWord(index) ? JNI_TRUE : JNI_FALSE;
}
