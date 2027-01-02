//
// Copyright RIME Developers
// Distributed under the BSD License
//
// Created by nameoverflow on 2018/11/14.
//

#include "corrector.h"

#include <algorithm>
#include <array>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <numeric>
#include <queue>
#include <rime/dict/table.h>
#include <rime/schema.h>
#include <rime/service.h>
#include <rime/ticket.h>

using namespace rime;
using namespace corrector;

// WhaleIME: 原版 keyboard_map 只含同行左右邻键，移动端拇指竖向误按（t↔f、a↔z 等）
// 完全覆盖不到。这里按 QWERTY 实际几何补上上下排斜向邻键（对齐 Kotlin 版
// SyllableTable.keyDistance 已验证的邻键模型），其余按键维持原样。
static const hash_map<char, hash_set<char>> keyboard_map = {
    {'1', {'2', 'q', 'w'}},
    {'2', {'1', '3', 'q', 'w', 'e'}},
    {'3', {'2', '4', 'w', 'e', 'r'}},
    {'4', {'3', '5', 'e', 'r', 't'}},
    {'5', {'4', '6', 'r', 't', 'y'}},
    {'6', {'5', '7', 't', 'y', 'u'}},
    {'7', {'6', '8', 'y', 'u', 'i'}},
    {'8', {'7', '9', 'u', 'i', 'o'}},
    {'9', {'8', '0', 'i', 'o', 'p'}},
    {'0', {'9', '-', 'o', 'p', '['}},
    {'-', {'0', '=', 'p', '[', ']'}},
    {'=', {'-', '[', ']', '\\'}},
    {'q', {'w', 'a'}},
    {'w', {'q', 'e', 'a', 's'}},
    {'e', {'w', 'r', 's', 'd'}},
    {'r', {'e', 't', 'd', 'f'}},
    {'t', {'r', 'y', 'f', 'g'}},
    {'y', {'t', 'u', 'g', 'h'}},
    {'u', {'y', 'i', 'h', 'j'}},
    {'i', {'u', 'o', 'j', 'k'}},
    {'o', {'i', 'p', 'k', 'l'}},
    {'p', {'o', 'l'}},
    {'[', {'p', ']'}},
    {']', {'[', '\\'}},
    {'\\', {']'}},
    {'a', {'s', 'q', 'w', 'z', 'x'}},
    {'s', {'a', 'd', 'w', 'e', 'z', 'x'}},
    {'d', {'s', 'f', 'e', 'r', 'x', 'c'}},
    {'f', {'d', 'g', 'r', 't', 'c', 'v'}},
    {'g', {'f', 'h', 't', 'y', 'v', 'b'}},
    {'h', {'g', 'j', 'y', 'u', 'b', 'n'}},
    {'j', {'h', 'k', 'u', 'i', 'n', 'm'}},
    {'k', {'j', 'l', 'i', 'o', 'm'}},
    {'l', {'k', 'o', 'p'}},
    {';', {'l', '\''}},
    {'\'', {';'}},
    {'z', {'x', 'a', 's'}},
    {'x', {'z', 'c', 's', 'd'}},
    {'c', {'x', 'v', 'd', 'f'}},
    {'v', {'c', 'b', 'f', 'g'}},
    {'b', {'v', 'n', 'g', 'h'}},
    {'n', {'b', 'm', 'h', 'j'}},
    {'m', {'n', 'j', 'k'}},
    {',', {'m', '.'}},
    {'.', {',', '/'}},
    {'/', {'.'}},

    // WhaleIME: 14 键（QW/ER/TY/UI/OP · AS/DF/GH/JK/L · ZX/CV/BN/M）的键码邻接。
    //
    // 14 键送进引擎的是「键位首字母大写」（QW→'Q'、ER→'E'…），与上面的 QWERTY
    // 小写表完全是两套字符；不补这一段，SubstCost 查不到就回退 4（> 阈值 2），
    // 「按错隔壁键」永远走不到替换纠错，只剩漏按/多按/换位可用。
    //
    // 同键的两个字母（q/w、e/r…）共用同一个键码，不需要也不应该进邻键表：
    // 它们由 schema 的 derive 段直接枚举成同一个拼写。
    // 大写字符目前只由九键/14 键产生，九键没有开 enable_correction，故对本表无影响。
    {'Q', {'E', 'A'}},
    {'E', {'Q', 'T', 'D'}},
    {'T', {'E', 'U', 'G'}},
    {'U', {'T', 'O', 'J'}},
    {'O', {'U', 'L'}},
    {'A', {'Q', 'D', 'Z'}},
    {'D', {'A', 'E', 'G', 'C'}},
    {'G', {'D', 'T', 'J', 'B'}},
    {'J', {'G', 'U', 'L', 'M'}},
    {'L', {'J', 'O'}},
    {'Z', {'A', 'C'}},
    {'C', {'Z', 'D', 'B'}},
    {'B', {'C', 'G', 'M'}},
    {'M', {'B', 'J'}},
};

void DFSCollect(const string& origin,
                const string& current,
                size_t ed,
                Script& result);

Script SymDeleteCollector::Collect(size_t edit_distance) {
  // TODO: specifically for 1 length str
  Script script;

  for (const auto& v : syllabary_) {
    DFSCollect(v, v, edit_distance, script);
  }

  return script;
}

void DFSCollect(const string& origin,
                const string& current,
                size_t ed,
                Script& result) {
  if (ed <= 0)
    return;
  for (size_t i = 0; i < current.size(); i++) {
    string temp = current;
    temp.erase(i, 1);
    Spelling spelling(origin);
    spelling.properties.tips = origin;
    result[temp].push_back(spelling);
    DFSCollect(origin, temp, ed - 1, result);
  }
}

void EditDistanceCorrector::ToleranceSearch(const Prism& prism,
                                            const string& key,
                                            Corrections* results,
                                            size_t threshold) {
  if (key.empty())
    return;
  size_t key_len = key.length();

  vector<size_t> jump_pos(key_len);

  auto match_next = [&](size_t& node, size_t& point) -> bool {
    auto res_val = trie_->traverse(key.c_str(), node, point, point + 1);
    if (res_val == -2)
      return false;
    if (res_val >= 0) {
      const auto current_input = key.substr(0, point);
      for (auto accessor = QuerySpelling(res_val); !accessor.exhausted();
           accessor.Next()) {
        auto origin = accessor.properties().tips;
        if (origin == current_input) {
          continue;  // early termination: this comparison is O(n)
        }
        auto distance = RestrictedDistance(origin, current_input, threshold);
        if (distance <= threshold) {  // only trace near words
          SyllableId corrected;
          if (prism.GetValue(origin, &corrected)) {
            for (auto target = const_cast<Prism&>(prism).QuerySpelling(corrected);
                 !target.exhausted(); target.Next()) {
              const auto props = target.properties();
              if (props.type >= kAbbreviation || props.is_correction)
                continue;
              results->Alter(target.syllable_id(),
                             {distance, corrected, target.syllable_id(), point,
                              origin.length(), props.type});
            }
          }
        }
      }
    }
    return true;
  };

  // pass through origin key, cache trie nodes
  size_t max_match = 0;
  for (size_t next_node = 0; max_match < key_len;) {
    jump_pos[max_match] = next_node;
    if (!match_next(next_node, max_match))
      break;
  }

  // start at the next position of deleted char
  for (size_t del_pos = 0; del_pos <= max_match; del_pos++) {
    size_t next_node = jump_pos[del_pos];
    for (size_t key_point = del_pos + 1; key_point < key_len;) {
      if (!match_next(next_node, key_point))
        break;
    }
  }
}

static const hash_set<char>& NeighborKeys(char key) {
  static const hash_set<char> empty;
  const auto it = keyboard_map.find(key);
  return it == keyboard_map.end() ? empty : it->second;
}

using SubstitutionCosts = std::array<std::array<uint8_t, 256>, 256>;

inline uint8_t SubstCost(char left, char right) {
  // 同一套 keyboard_map 只初始化一次；DP 热路径不再做哈希表查询。
  static const SubstitutionCosts costs = [] {
    SubstitutionCosts table;
    for (auto& row : table)
      row.fill(4);
    for (size_t i = 0; i < table.size(); ++i)
      table[i][i] = 0;
    for (const auto& entry : keyboard_map) {
      for (char neighbor : entry.second)
        table[(uint8_t)entry.first][(uint8_t)neighbor] = 1;
    }
    return table;
  }();
  return costs[(uint8_t)left][(uint8_t)right];
}

// This nice O(min(m, n)) implementation is from
// https://en.wikibooks.org/wiki/Algorithm_Implementation/Strings/Levenshtein_distance#C++
Distance EditDistanceCorrector::LevenshteinDistance(const std::string& s1,
                                                    const std::string& s2) {
  // To change the type this function manipulates and returns, change
  // the return type and the types of the two variables below.
  auto s1len = (size_t)s1.size();
  auto s2len = (size_t)s2.size();

  auto column_start = (decltype(s1len))1;

  auto* column = new decltype(s1len)[s1len + 1];
  std::iota(column + column_start - 1, column + s1len + 1, column_start - 1);

  for (auto x = column_start; x <= s2len; x++) {
    column[0] = x;
    auto last_diagonal = x - column_start;
    for (auto y = column_start; y <= s1len; y++) {
      auto old_diagonal = column[y];
      auto possibilities = {column[y] + 1, column[y - 1] + 1,
                            last_diagonal + SubstCost(s1[y - 1], s2[x - 1])};

      column[y] = (std::min)(possibilities);
      last_diagonal = old_diagonal;
    }
  }
  auto result = column[s1len];
  delete[] column;
  return result;
}

// L's distance with transposition allowed
Distance EditDistanceCorrector::RestrictedDistance(const std::string& s1,
                                                   const std::string& s2,
                                                   Distance threshold) {
  auto len1 = s1.size();
  auto len2 = s2.size();
  vector<size_t> d((len1 + 1) * (len2 + 1));

  auto index = [len2](size_t i, size_t j) { return i * (len2 + 1) + j; };

  d[0] = 0;
  for (size_t i = 1; i <= len1; ++i)
    d[index(i, 0)] = i * 2;
  for (size_t i = 1; i <= len2; ++i)
    d[index(0, i)] = i * 2;

  for (size_t i = 1; i <= len1; ++i) {
    auto min_d = threshold + 1;
    for (size_t j = 1; j <= len2; ++j) {
      d[index(i, j)] =
          (std::min)({d[index(i - 1, j)] + 2, d[index(i, j - 1)] + 2,
                      d[index(i - 1, j - 1)] +
                          SubstCost(s1[i - 1], s2[j - 1])});
      if (i > 1 && j > 1 && s1[i - 2] == s2[j - 1] && s1[i - 1] == s2[j - 2]) {
        d[index(i, j)] = (std::min)(d[index(i, j)], d[index(i - 2, j - 2)] + 2);
      }
      min_d = (std::min)(min_d, d[index(i, j)]);
    }
    // early termination: do not continue if too far
    if (min_d > threshold)
      return min_d;
  }
  return (uint8_t)d[index(len1, len2)];
}
bool EditDistanceCorrector::Build(const Syllabary& syllabary,
                                  const Script* script,
                                  uint32_t dict_file_checksum,
                                  uint32_t schema_file_checksum) {
  Syllabary correct_syllabary;
  if (script && !script->empty()) {
    for (const auto& v : *script) {
      correct_syllabary.insert(v.first);
    }
  } else {
    correct_syllabary = syllabary;
  }

  SymDeleteCollector collector(correct_syllabary);
  auto correction_script = collector.Collect((size_t)1);

  return Prism::Build(syllabary, &correction_script, dict_file_checksum,
                      schema_file_checksum);
}
EditDistanceCorrector::EditDistanceCorrector(const path& file_path)
    : Prism(file_path) {}

static void LegacyToleranceSearch(const Prism& prism,
                                  const string& key,
                                  Corrections* results,
                                  size_t threshold) {
  if (key.empty())
    return;

  using record = struct {
    size_t node_pos;    // trie 当前节点
    size_t idx;         // 下一个待匹配的输入位置
    size_t distance;
    char ch;            // 在 idx 处实际参与匹配的字符（替换语义）
    size_t inserts;     // 本路径已经用掉的「插入」次数（见下面的插入限流）
    size_t insert_at;   // 最近一次插入所在的输入位置（限定连写漏字）
    size_t spelling_len;  // trie 已经吃掉的字母数（= 音节拼写长度）
  };

  // WhaleIME: 原实现只有"邻键替换"一种编辑操作，漏打/多打/相邻颠倒三类
  // 高频误按永远走不到（如 "zhonguo"→"zhong'guo" 需要在音节起点前插入字母，
  // "niha"→"nihao" 需要在输入末尾插入字母）。这里把 BFS 扩展为通用的
  // 键盘误按编辑自动机。代价按"误按次数"计（Levenshtein 式）：
  //   替换（邻键，代价 1）
  //   插入（漏打字母，代价 1；trie 多吃一个字母、输入不动，含输入末尾）
  //   删除（多打字母，代价 1；跳过一个输入字符、trie 不动）
  //   换位（相邻颠倒，代价 2；等价于两次替换，如 "chagne"→"change"）
  // threshold=2 时：任意两次"单键"误按的组合。惩罚按距离缩放
  // （kCorrectionCredibility × distance），漏打一档与按错一档同价。
  const size_t kInsertCost = 1;
  const size_t kDeleteCost = 1;
  const size_t kTransposeCost = 2;
  // WhaleIME: 一段连写漏字最多补几个字母（见下面「插入」分支的说明）。
  // 上限还可以由 threshold 再压（补两个字就吃满两档预算）。
  const size_t kMaxInsertRun = 2;
  static const char* kAlphabet = "abcdefghijklmnopqrstuvwxyz";
  const size_t key_len = key.size();
  // 本地可写缓冲，末尾补一位哨兵：让"在输入末尾之后再插入一个字母"
  // （漏打尾字母）也能走 trie
  string buf = key;
  buf.push_back('\0');

  std::queue<record> queue;
  queue.push({0, 0, 0, key[0], 0, 0, 0});
  for (auto subst : NeighborKeys(key[0])) {
    queue.push({0, 0, 1, subst, 0, 0, 0});
  }

  auto record_result = [&](size_t distance, int val, size_t consumed,
                           size_t spelling_len) {
    if (val < 0)
      return;
    // WhaleIME 2026-11-19: 长度比例的合理性闸门。
    // 编辑距离只数「操作次数」，不区分「这个音节本来有多长」。删字/补字把
    // 比例拉开以后，「3 个按键被 1 个字母的音节吃掉」（hoa→a：删掉 h、o）
    // 和「3 个按键被 7 个字母的音节吃掉」（hoa→asakawa：细胞词库里的罗马字，
    // 补 4 个删 2 个）在距离上都是 2，于是一堆不可能的音节把名额占满、把
    // 真正只差一两个键的音节（hao）挤掉。
    // 真实误按不会让音节长度和按键数的比例离开 [1/2, 2]：漏一个字母最多
    // 让拼写比按键多 1（shg→shang 是 5:3），多打一个字母最多少 1。超出这个
    // 比例的「解释」不算误按，直接丢。
    const size_t kMaxLengthRatio = 2;
    if (spelling_len > consumed * kMaxLengthRatio ||
        consumed > spelling_len * kMaxLengthRatio)
      return;
    // WhaleIME: 同一音节在同一个起点上可能被多条编辑路径命中，而且**跨度不同**
    // （"wam" 里往 wa 后插一个 n 也能拼出 wan，只消耗 2 字节；m→n 邻键替换则
    // 消耗 3 字节）。这些是不同长度的边，必须各自保留 —— 只按音节去重会把
    // 「吃掉更多输入」的那条丢掉，see rime-corrector-whale.h。
    // 同一条跨度上只留误按最少的那份解释。
    if (distance == 0 || consumed == 0)
      return;
    const SyllableId spelling_id = (SyllableId)val;
    for (auto accessor = const_cast<Prism&>(prism).QuerySpelling(spelling_id);
         !accessor.exhausted(); accessor.Next()) {
      const auto props = accessor.properties();
      if (props.type >= kAbbreviation || props.is_correction)
        continue;
      const SyllableId syllable_id = accessor.syllable_id();
      results->Alter(syllable_id,
                     {distance, spelling_id, syllable_id, consumed,
                      spelling_len, props.type});
    }
  };

  for (; !queue.empty(); queue.pop()) {
    record rec = queue.front();  // 拷贝：traverse 会原地改写 node/idx
    size_t node = rec.node_pos;

    // ---- 插入：trie 多吃一个字母，输入不动（漏打字母）----
    // 把插入字母临时写到 buf[rec.idx] 让 trie 前进一步，但输入指针留在
    // rec.idx：终态的输入消耗量是 rec.idx，恢复匹配也从 rec.idx 继续。
    //
    // WhaleIME 2026-11-19: 允许**一段连写的漏字**（最多 kMaxInsertRun 个），
    // 但第二次以及之后的插入必须紧跟前一次（同一个 rec.idx），不能散落在音节
    // 各处：
    //   shgyici 的 shang：用户把 an 两个字母一起漏成了 "shg"，只在
    //   「sh 之后」这一个位置补字才是这件事；散开补字（sha 后补一个、再往别处
    //   补一个）只是把任何短音节硬凑成任意音节。
    // 2026-11-10 的限制是「一条路径最多插一个字母」，它的动机（枚举 2 字节输入
    // 的所有双插入 → 每顶点 180+ 条纠错音节 → 组句路径爆炸，yiuxi 646 ms）在
    // 「连写漏字」下不再成立：每个插入态只有 26 个分支（而不是 26×26），且音节
    // 越长、可用插入位置越少。上限仍由 threshold 兜住（两次插入吃满预算）。
    const bool insert_allowed =
        rec.distance + kInsertCost <= threshold &&
        (rec.inserts == 0 ||
         (rec.inserts < kMaxInsertRun && rec.insert_at == rec.idx));
    if (insert_allowed) {
      for (const char* pc = kAlphabet; *pc; ++pc) {
        size_t n = node, p = rec.idx;
        buf[rec.idx] = *pc;
        auto val = prism.trie().traverse(buf.c_str(), n, p, rec.idx + 1);
        if (val != -2) {
          record_result(rec.distance + kInsertCost, val, rec.idx,
                        rec.spelling_len + 1);
          queue.push({n, rec.idx, rec.distance + kInsertCost, key[rec.idx],
                      rec.inserts + 1, rec.idx, rec.spelling_len + 1});
        }
      }
      buf[rec.idx] = key[rec.idx];
    }

    // ---- 删除：跳过一个输入字符，trie 不动（多打字母）----
    if (rec.distance + kDeleteCost <= threshold) {
      if (rec.idx + 1 < key_len) {
        queue.push({node, rec.idx + 1, rec.distance + kDeleteCost,
                    key[rec.idx + 1], rec.inserts, rec.insert_at,
                    rec.spelling_len});
      } else if (rec.idx + 1 == key_len && rec.idx > 0) {
        // 删掉的是最后一个输入字符：音节即当前节点，用空区间查询终态
        size_t n = node, p = rec.idx;
        auto val = prism.trie().traverse(buf.c_str(), n, p, rec.idx);
        record_result(rec.distance + kDeleteCost, val, rec.idx,
                      rec.spelling_len);
      }
    }

    // ---- 换位：相邻两个输入字符颠倒 ----
    if (rec.distance + kTransposeCost <= threshold && rec.idx + 1 < key_len) {
      size_t n = node, p = rec.idx;
      std::swap(buf[rec.idx], buf[rec.idx + 1]);
      auto val = prism.trie().traverse(buf.c_str(), n, p, rec.idx + 2);
      std::swap(buf[rec.idx], buf[rec.idx + 1]);
      if (val != -2) {
        record_result(rec.distance + kTransposeCost, val, p,
                      rec.spelling_len + 2);
        if (p < key_len) {
          queue.push({n, p, rec.distance + kTransposeCost, key[p], rec.inserts,
                      rec.insert_at, rec.spelling_len + 2});
        }
      }
    }

    // ---- 主操作：消费 rec.ch（原样或替换后的邻键）----
    buf[rec.idx] = rec.ch;
    size_t idx = rec.idx;
    auto val = prism.trie().traverse(buf.c_str(), node, idx, rec.idx + 1);
    buf[rec.idx] = key[rec.idx];
    if (val == -2)
      continue;
    record_result(rec.distance, val, idx, rec.spelling_len + 1);
    if (idx < key_len) {
      queue.push({node, idx, rec.distance, key[idx], rec.inserts,
                  rec.insert_at, rec.spelling_len + 1});
      if (rec.distance < threshold) {
        for (auto subst : NeighborKeys(key[idx])) {
          queue.push({node, idx, rec.distance + 1, subst, rec.inserts,
                      rec.insert_at, rec.spelling_len + 1});
        }
      }
    } else if (rec.distance + kInsertCost <= threshold &&
               (rec.inserts == 0 ||
                (rec.inserts < kMaxInsertRun && rec.insert_at == key_len))) {
      // 输入已耗尽：漏打尾字母（"niha"→"nihao"），在哨兵位再插一个字母
      for (const char* pc = kAlphabet; *pc; ++pc) {
        size_t n = node, p = key_len;
        buf[key_len] = *pc;
        auto ival = prism.trie().traverse(buf.c_str(), n, p, key_len + 1);
        if (ival != -2) {
          // length 语义是"消耗的输入长度"：漏打尾字母时输入已全部耗尽，
          // 音节比输入长一个字符，消耗量仍是 key_len 而非哨兵位 p
          record_result(rec.distance + kInsertCost, ival, key_len,
                        rec.spelling_len + 1);
        }
      }
      buf[key_len] = '\0';
    }
  }
}

// WhaleIME: 音节词频先验 —— 词库里以该音节开头的、权重最高的那个词条的权重。
// 它回答的是「这个音节能组出多常用的词」，用于在每段/每距离档名额有限时裁决
// 保留哪几条纠错音节（旧口径是音节 id 小者优先，与可用性毫无关系，见 C18）。
// 词条在 table 里按权重降序存放，取前 kPriorSamples 条的最大值即可，成本可忽略。
static double SyllablePrior(Table* table, SyllableId syllable_id) {
  if (!table || syllable_id < 0)
    return 0.;
  const int kPriorSamples = 4;
  double best = 0.;
  auto accessor = table->QueryWords(syllable_id);
  for (int i = 0; i < kPriorSamples && !accessor.exhausted();
       ++i, accessor.Next()) {
    const table::Entry* entry = accessor.entry();
    if (entry && entry->weight > best)
      best = entry->weight;
  }
  return best;
}

bool NearSearchCorrector::Configure(const Script& script,
                                    Prism& prism,
                                    Table* table) {
  catalog_.clear();
  catalog_target_count_ = 0;
  max_spelling_length_ = 0;
  configured_ = false;
  catalog_.reserve(script.size());
  hash_map<SyllableId, double> prior_cache;

  for (const auto& entry : script) {
    if (entry.first.empty())
      continue;
    int value = -1;
    if (!prism.GetValue(entry.first, &value)) {
      LOG(ERROR) << "correction catalog key is absent from prism: "
                 << entry.first;
      continue;
    }
    CorrectionSpelling item{entry.first, (SyllableId)value, {}};
    auto accessor = prism.QuerySpelling(item.spelling_id);
    for (const auto& spelling : entry.second) {
      if (accessor.exhausted()) {
        LOG(ERROR) << "correction catalog and prism target count differ: "
                   << entry.first;
        break;
      }
      const auto props = accessor.properties();
      // Prism::Build() 按 Script 中 Spelling 的顺序保存 descriptor；此处用同一
      // 份已部署 Script 与 Prism 对齐取得实际音节 id，不把 spelling id 强转为音节 id。
      if (spelling.properties.type < kAbbreviation &&
          props.type < kAbbreviation && !props.is_correction) {
        const SyllableId syllable_id = accessor.syllable_id();
        auto target = std::find_if(
            item.targets.begin(), item.targets.end(),
            [syllable_id](const CorrectionTarget& target) {
              return target.syllable_id == syllable_id;
            });
        if (target == item.targets.end()) {
          auto cached = prior_cache.find(syllable_id);
          double prior = 0.;
          if (cached != prior_cache.end()) {
            prior = cached->second;
          } else {
            prior = SyllablePrior(table, syllable_id);
            prior_cache[syllable_id] = prior;
          }
          item.targets.push_back({syllable_id, props.type, prior});
        } else if (props.type < target->spelling_type) {
          target->spelling_type = props.type;
        }
      }
      accessor.Next();
    }
    if (item.targets.empty())
      continue;
    max_spelling_length_ =
        (std::max)(max_spelling_length_, item.text.length());
    catalog_target_count_ += item.targets.size();
    catalog_.push_back(std::move(item));
  }

  configured_ = !catalog_.empty();
  if (!configured_)
    LOG(ERROR) << "correction catalog is empty; correction scan is disabled";
  if (::getenv("CORR_STATS")) {
    fprintf(stderr,
            "[corr] configure catalog=%zu catalog_targets=%zu "
            "max_spelling_len=%zu configured=%d\n",
            catalog_.size(), catalog_target_count_, max_spelling_length_,
            configured_ ? 1 : 0);
  }
  return configured_;
}

static bool UseLegacyCorrectionSearch() {
  static const bool legacy = [] {
    const char* algorithm = ::getenv("CORR_ALGO");
    return algorithm && ::strcmp(algorithm, "legacy") == 0;
  }();
  return legacy;
}

void NearSearchCorrector::ToleranceSearch(const Prism& prism,
                                          const string& key,
                                          Corrections* results,
                                          size_t threshold) {
  if (!results)
    return;
  results->legacy = UseLegacyCorrectionSearch();
  results->configured = configured_;
  results->catalog_size = catalog_.size();
  results->catalog_targets = catalog_target_count_;
  results->max_spelling_length = max_spelling_length_;
  if (key.empty())
    return;
  if (results->legacy) {
    LegacyToleranceSearch(prism, key, results, threshold);
    return;
  }
  // 配置失败时保留精确图，但绝不悄悄回退到高成本 BFS。
  if (!configured_)
    return;

  const uint8_t unreachable = (std::numeric_limits<uint8_t>::max)();
  size_t dp_cells = 0;
  const size_t max_columns = max_spelling_length_ + threshold + 1;
  if (dp_buffer_.size() < 3 * max_columns)
    dp_buffer_.resize(3 * max_columns);

  for (const auto& item : catalog_) {
    const string& spelling = item.text;
    const size_t m = spelling.size();
    const size_t n = (std::min)(key.size(), m + threshold);
    const size_t columns = n + 1;
    uint8_t* const rows = dp_buffer_.data();
    // 只有第 0 行需要完整初始化；后续行的带内单元与两个边界都会覆盖，
    // 带外值不会被插入/删除/换位读取。
    std::fill(rows, rows + columns, unreachable);
    const auto add_cost = [threshold, unreachable](uint8_t value,
                                                   size_t cost) -> uint8_t {
      const size_t sum = (size_t)value + cost;
      return sum > threshold ? unreachable : (uint8_t)sum;
    };

    rows[0] = 0;
    for (size_t j = 1; j <= (std::min)(n, threshold); ++j)
      rows[j] = (uint8_t)j;

    bool completed = true;
    for (size_t i = 1; i <= m; ++i) {
      const size_t j_begin = i > threshold ? i - threshold : 1;
      const size_t j_end = (std::min)(n, i + threshold);
      if (j_begin > j_end) {
        completed = false;
        break;
      }
      uint8_t* const current = rows + (i % 3) * columns;
      const uint8_t* const previous = rows + ((i + 2) % 3) * columns;
      const uint8_t* const previous2 = rows + ((i + 1) % 3) * columns;
      current[0] = i <= threshold ? (uint8_t)i : unreachable;
      // 行带每次最多平移一格；补两个边界即可，无需清空整行或整张矩阵。
      if (j_begin > 1)
        current[j_begin - 1] = unreachable;
      if (j_end + 1 < columns)
        current[j_end + 1] = unreachable;

      uint8_t row_min = unreachable;
      for (size_t j = j_begin; j <= j_end; ++j) {
        uint8_t distance = add_cost(previous[j], 1);  // 插入
        distance = (std::min)(distance, add_cost(current[j - 1], 1));  // 删除
        distance = (std::min)(
            distance,
            add_cost(previous[j - 1],
                     SubstCost(spelling[i - 1], key[j - 1])));
        if (i > 1 && j > 1 && spelling[i - 2] == key[j - 1] &&
            spelling[i - 1] == key[j - 2]) {
          distance = (std::min)(distance, add_cost(previous2[j - 2], 2));
        }
        current[j] = distance;
        row_min = (std::min)(row_min, distance);
        ++dp_cells;
      }
      if (row_min > threshold) {
        completed = false;
        break;
      }
    }
    if (!completed)
      continue;

    const uint8_t* const final_row = rows + (m % 3) * columns;
    const size_t j_begin = m > threshold ? m - threshold : 1;
    const size_t j_end = (std::min)(n, m + threshold);
    // WhaleIME 2026-12-27: 输入比拼写多出来的部分可能是「多按的键」（j > m），
    // 但若这个拼写只消费前 m 个按键就已经有更小的编辑距离，后面多吃的字符
    // 纯粹是尾部删除、并没有让匹配变好 —— 它会把下一个音节的首字母吞掉：
    // jiankanglei 的 kang 若吃进 "kangl"，选「肩扛」后只剩 ei，类（lei）再也选不到。
    // 保留「多吃按键确实换来更小距离」的对齐（如 zhoong → zhong），
    // 只剪掉严格劣于短前缀的尾部延长边。
    const uint8_t shorter_prefix_distance =
        (m < columns) ? final_row[m] : unreachable;
    for (size_t j = j_begin; j <= j_end; ++j) {
      const size_t distance = final_row[j];
      if (distance == 0 || distance > threshold)
        continue;
      if (j > m && shorter_prefix_distance < distance)
        continue;
      if (m > j * 2 || j > m * 2)
        continue;
      for (const auto& target : item.targets) {
        results->Alter(target.syllable_id,
                       {distance, item.spelling_id, target.syllable_id, j, m,
                        target.spelling_type, target.prior});
      }
    }
  }
  results->dp_cells += dp_cells;
}

void CorrectorComponent::Unified::ToleranceSearch(const Prism& prism,
                                                  const string& key,
                                                  Corrections* results,
                                                  size_t tolerance) {
  for (auto& c : contents) {
    c->ToleranceSearch(prism, key, results, tolerance);
  }
}
CorrectorComponent::CorrectorComponent()
    : resolver_(Service::instance().CreateDeployedResourceResolver(
          {"corrector", "", ".correction.bin"})) {}

Corrector* CorrectorComponent::Create(const Ticket& /*ticket*/) noexcept {
  // Don't use edit distance based correction for now.
#if 0
  if (!ticket.schema) return nullptr;
  Config* config = ticket.schema->config();
  string prism_name;
  if (!config->GetString(ticket.name_space + "/prism", &prism_name)) {
    config->GetString(ticket.name_space + "/dictionary", &prism_name);
  }

  auto file_path = resolver_->ResolvePath(prism_name);

  auto ed_corrector = New<EditDistanceCorrector>(file_path);
  if (ed_corrector->Load()) {
    return Combine(New<NearSearchCorrector>(), ed_corrector);
  } else {
    return new NearSearchCorrector();
  }
#endif
  return new NearSearchCorrector();
}
