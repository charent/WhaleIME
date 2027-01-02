//
// Copyright RIME Developers
// Distributed under the BSD License
//
// Created by nameoverflow on 2018/11/14.
//
// WhaleIME: 上游的 Corrections 以「音节」为键，一个音节在同一处只能留一条解释。
// 但同一个音节在同一个起点上可能被多条编辑路径命中，**跨度不同、代价不同**：
//   hoafe 里的 hao：`ho` 后插一个 a（错 1 键、吃掉 2 字节），
//                   或 `hoa` 换位成 hao（错 2 键、吃掉 3 字节）。
// 只按音节去重会留下前者、丢掉后者，于是「hao+de」这条需要 hao 覆盖 3 字节的
// 路径永远组不出来 —— 好的（hao'de）在 hoafe 的候选里完全消失，差的（cha'de，
// cha 正好有一条 3 字节 2 键的解释）独占首位。
// 也就是说：**多音节纠错不仅要求每个音节都能被纠正，还要求每个音节能以
// 「这次的跨度」被纠正**，按音节去重直接把后一半能力砍掉了。
// 这里把键改成「音节 + 跨度」，同一音节的不同跨度各自保留（每条跨度只留
// 距离最小的那条解释），由音节图决定这些不同长度的边怎么参与竞争。
//

#ifndef RIME_CORRECTOR_H_
#define RIME_CORRECTOR_H_

#include <rime/algo/algebra.h>
#include <rime/algo/spelling.h>
#include <rime/common.h>
#include <rime/component.h>
#include <rime/dict/prism.h>
#include <rime/dict/vocabulary.h>

namespace rime {
struct Ticket;

class SymDeleteCollector {
 public:
  explicit SymDeleteCollector(const Syllabary& syllabary)
      : syllabary_(syllabary) {}

  Script Collect(size_t edit_distance);

 private:
  const Syllabary& syllabary_;
};

namespace corrector {
using Distance = size_t;

struct CorrectionTarget {
  SyllableId syllable_id = -1;
  SpellingType spelling_type = kNormalSpelling;
  // 该音节的词频先验（见 Correction::prior），在 Configure 时算一次。
  double prior = 0.;
};

struct CorrectionSpelling {
  string text;
  SyllableId spelling_id = -1;
  vector<CorrectionTarget> targets;
};

struct Correction {
  size_t distance = 0;
  SyllableId spelling_id = -1;   // Prism 拼写 id，仅供 QuerySpelling()
  SyllableId syllable_id = -1;   // 实际音节 id，用于去重和图边
  size_t length = 0;             // 消费的输入字节数
  size_t spelling_length = 0;    // 有效拼写的字节数
  SpellingType spelling_type = kNormalSpelling;
  // WhaleIME: 该音节的词频先验（词库里以它为起点的最常用词条的权重）。
  // 局部名额截断时用它裁决「哪几条纠错音节值得进图」—— 与「这个音节能组出多常用的
  // 词」正相关，取代原来的「音节 id 小者优先」（id 与可用性无关）。见 C18。
  double prior = 0.;
};

// WhaleIME: 键 = 实际音节 + 消耗跨度。高 20 位放实际音节 id、低 20 位放
// 跨度；当前词表音节数和单次输入长度均远小于 20 位上限，扩大范围时必须同步改键布局。
class Corrections : public hash_map<uint64_t, Correction> {
 public:
  static uint64_t Key(SyllableId syllable_id, size_t length) {
    static_assert(sizeof(SyllableId) <= sizeof(uint32_t),
                  "Corrections key requires a 32-bit syllable id");
    return ((uint64_t)syllable_id << 20) | (uint64_t)(length & 0xFFFFF);
  }

  inline void Alter(SyllableId syllable_id, const Correction& correction) {
    if (correction.distance == 0 || correction.length == 0)
      return;
    ++raw_hits;
    const uint64_t key = Key(syllable_id, correction.length);
    auto it = find(key);
    if (it == end()) {
      emplace(key, correction);
      return;
    }
    ++duplicate_targets;
    const Correction& current = it->second;
    bool better = correction.distance < current.distance;
    if (correction.distance == current.distance) {
      if (correction.spelling_type != current.spelling_type) {
        better = correction.spelling_type < current.spelling_type;
      } else {
        better = correction.spelling_id < current.spelling_id;
      }
    }
    if (better)
      it->second = correction;
  }

  // CORR_STATS=1 使用的本次起点统计；不参与纠错语义。
  bool legacy = false;
  bool configured = false;
  size_t catalog_size = 0;
  size_t catalog_targets = 0;
  size_t max_spelling_length = 0;
  size_t dp_cells = 0;
  size_t raw_hits = 0;
  size_t duplicate_targets = 0;
};
}  // namespace corrector

/**
 * The unify interface of correctors
 */
class Corrector : public Class<Corrector, const Ticket&> {
 public:
  virtual ~Corrector() = default;
  RIME_DLL virtual void ToleranceSearch(const Prism& prism,
                                        const string& key,
                                        corrector::Corrections* results,
                                        size_t tolerance) = 0;
};

class CorrectorComponent : public Corrector::Component {
 public:
  CorrectorComponent();
  ~CorrectorComponent() override = default;
  Corrector* Create(const Ticket& ticket) noexcept override;

 private:
  template <class... Cs>
  static Corrector* Combine(Cs... args);

  the<ResourceResolver> resolver_;

  class Unified : public Corrector {
   public:
    Unified() = default;
    RIME_DLL void ToleranceSearch(const Prism& prism,
                                  const string& key,
                                  corrector::Corrections* results,
                                  size_t tolerance) override;
    template <class... Cs>
    void Add(Cs... args) {
      contents = {args...};
    }

   private:
    vector<of<Corrector>> contents = {};
  };
};

class EditDistanceCorrector : public Corrector, public Prism {
 public:
  ~EditDistanceCorrector() override = default;
  RIME_DLL explicit EditDistanceCorrector(const path& file_path);

  RIME_DLL bool Build(const Syllabary& syllabary,
                      const Script* script = nullptr,
                      uint32_t dict_file_checksum = 0,
                      uint32_t schema_file_checksum = 0);

  RIME_DLL void ToleranceSearch(const Prism& prism,
                                const string& key,
                                corrector::Corrections* results,
                                size_t tolerance) override;
  corrector::Distance LevenshteinDistance(const std::string& s1,
                                          const std::string& s2);
  corrector::Distance RestrictedDistance(const std::string& s1,
                                         const std::string& s2,
                                         corrector::Distance threshold);
};

class Table;

class RIME_DLL NearSearchCorrector : public Corrector {
 public:
  NearSearchCorrector() = default;
  ~NearSearchCorrector() override = default;

  // 从当前已部署 schema 的有效 Script 和对应 Prism 构建一次扫描目录。
  // table 用于给每个音节取词频先验（Correction::prior），可为空。
  bool Configure(const Script& script, Prism& prism, Table* table = nullptr);
  void ToleranceSearch(const Prism& prism,
                       const string& key,
                       corrector::Corrections* results,
                       size_t tolerance) override;

 private:
  vector<corrector::CorrectionSpelling> catalog_;
  size_t catalog_target_count_ = 0;
  size_t max_spelling_length_ = 0;
  bool configured_ = false;
  // 三行滚动 DP：当前行、上一行、上两行（换位）；跨顶点复用，避免反复分配。
  vector<uint8_t> dp_buffer_;
};

template <class... Cs>
Corrector* CorrectorComponent::Combine(Cs... args) {
  auto* u = new Unified();
  u->Add(args...);
  return u;
}

}  // namespace rime

#endif  // RIME_CORRECTOR_H_
