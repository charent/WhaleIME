//
// Copyright RIME Developers
// Distributed under the BSD License
//
// simplistic sentence-making
//
// 2011-10-06 GONG Chen <chen.sst@gmail.com>
//

#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <functional>

#include <rime/candidate.h>
#include <rime/config.h>
#include <rime/dict/vocabulary.h>
#include <rime/gear/grammar.h>
#include <rime/gear/poet.h>

namespace rime {

static bool CorrStatsEnabled() {
  static const bool enabled = ::getenv("CORR_STATS") != nullptr;
  return enabled;
}

static size_t ReadMaxCorrectionEdits(Config* config) {
  bool enable_correction = false;
  if (!config ||
      !config->GetBool("translator/enable_correction", &enable_correction) ||
      !enable_correction) {
    return 0;
  }
  // WhaleIME 2026-11-30: 累计预算默认 3（与 script_translator 的 CorrMaxTotalEdits 一致）。
  // 三误按本来就要 3 次编辑，预算 2 直接把目标词判死；旧排序下预算 3 的负结论见
  // docs/pinyin-correction-debugging.md C19，改排序后双/单误按都更好（见 C20）。
  static const size_t budget = [] {
    const char* env = ::getenv("CORR_MAX_TOTAL_EDITS");
    if (!env)
      return (size_t)3;
    const int value = ::atoi(env);
    return value >= 0 ? (size_t)value : (size_t)3;
  }();
  return budget;
}

// internal data structure used during the sentence making process.
// the output line of the algorithm is transformed to an<Sentence>.
struct Line {
  // be sure the pointer to predecessor Line object is stable. it works since
  // pointer to values stored in std::map and std::unordered_map are stable.
  const Line* predecessor;
  // as long as the word graph lives, pointers to entries are valid.
  const DictEntry* entry;
  size_t end_pos;
  double weight;
  size_t text_hash;  // for dedup
  size_t correction_edits;

  static const Line kEmpty;

  bool empty() const { return !predecessor && !entry; }

  string last_word() const { return entry ? entry->text : string(); }

  struct Components {
    vector<const Line*> lines;

    Components(const Line* line) {
      for (const Line* cursor = line; !cursor->empty();
           cursor = cursor->predecessor) {
        lines.push_back(cursor);
      }
    }

    decltype(lines.crbegin()) begin() const { return lines.crbegin(); }
    decltype(lines.crend()) end() const { return lines.crend(); }
  };

  Components components() const { return Components(this); }

  string context() const {
    // look back 2 words
    return empty() ? string()
           : !predecessor || predecessor->empty()
               ? last_word()
               : predecessor->last_word() + last_word();
  }

  vector<size_t> word_lengths() const {
    vector<size_t> lengths;
    size_t last_end_pos = 0;
    for (const auto* c : components()) {
      lengths.push_back(c->end_pos - last_end_pos);
      last_end_pos = c->end_pos;
    }
    return lengths;
  }
};

const Line Line::kEmpty{nullptr, nullptr, 0, 0.0, 0, 0};

inline static Grammar* create_grammar(Config* config) {
  if (auto* grammar = Grammar::Require("grammar")) {
    return grammar->Create(config);
  }
  return nullptr;
}

Poet::Poet(const Language* language, Config* config, Compare compare)
    : language_(language),
      grammar_(create_grammar(config)),
      compare_(compare),
      max_correction_edits_(ReadMaxCorrectionEdits(config)) {}

Poet::~Poet() = default;

void Poet::PrintCorrectionStats() const {
  if (CorrStatsEnabled()) {
    fprintf(stderr,
            "[poet] total_edit_budget=%zu over_budget_lines=%zu "
            "beam_states=%zu\n",
            max_correction_edits_, over_budget_lines_, beam_states_);
  }
}

bool Poet::CompareWeight(const Line& one, const Line& other) {
  return one.weight < other.weight;
}

// returns true if one is less than other.
bool Poet::LeftAssociateCompare(const Line& one, const Line& other) {
  if (one.weight < other.weight)
    return true;
  if (one.weight == other.weight) {
    auto one_word_lens = one.word_lengths();
    auto other_word_lens = other.word_lengths();
    // less words is more favorable
    if (one_word_lens.size() > other_word_lens.size())
      return true;
    if (one_word_lens.size() == other_word_lens.size()) {
      return std::lexicographical_compare(
          one_word_lens.begin(), one_word_lens.end(), other_word_lens.begin(),
          other_word_lens.end());
    }
  }
  return false;
}

// 同一末词但已消耗误按数不同的路径是不同状态；否则高分但耗尽预算的
// 路径会挤掉低分、仍可继续接纠错词的路径。std::map 同时保证 predecessor 指针稳定。
using LineStateKey = pair<string, size_t>;
using LineCandidates = map<LineStateKey, Line>;

template <int N>
static vector<const Line*> find_top_candidates(const LineCandidates& candidates,
                                               Poet::Compare compare) {
  vector<const Line*> top;
  top.reserve(N + 1);
  for (const auto& candidate : candidates) {
    auto pos = std::upper_bound(
        top.begin(), top.end(), &candidate.second,
        [&](const Line* a, const Line* b) { return compare(*b, *a); });  // desc
    if (pos - top.begin() >= N)
      continue;
    top.insert(pos, &candidate.second);
    if (top.size() > N)
      top.pop_back();
  }
  return top;
}

using UpdateLineCandidate = function<void(const Line& candidate)>;

struct BeamSearch {
  using State = LineCandidates;

  static constexpr int kMaxLineCandidates = 7;

  static void Initiate(State& initial_state) {
    initial_state.emplace(LineStateKey{"", 0}, Line::kEmpty);
  }

  static size_t StateSize(const State& state) { return state.size(); }

  static void ForEachCandidate(const State& state,
                               Poet::Compare compare,
                               UpdateLineCandidate update) {
    auto top_candidates =
        find_top_candidates<kMaxLineCandidates>(state, compare);
    for (const auto* candidate : top_candidates) {
      update(*candidate);
    }
  }

  static Line& BestLineToUpdate(State& state, const Line& new_line) {
    return state[{new_line.last_word(), new_line.correction_edits}];
  }

  static const Line& BestLineInState(const State& final_state,
                                     const Poet::Compare& compare) {
    const Line* best = nullptr;
    for (const auto& candidate : final_state) {
      if (!best || compare(*best, candidate.second)) {
        best = &candidate.second;
      }
    }
    return best ? *best : Line::kEmpty;
  }
};

struct DynamicProgramming {
  using State = Line;

  static void Initiate(State& initial_state) { initial_state = Line::kEmpty; }

  static size_t StateSize(const State&) { return 1; }

  static void ForEachCandidate(const State& state,
                               Poet::Compare /*compare*/,
                               UpdateLineCandidate update) {
    update(state);
  }

  static Line& BestLineToUpdate(State& state, const Line& /*new_line*/) {
    return state;
  }

  static Line BestLineInState(const State& final_state,
                              const Poet::Compare& /*compare*/) {
    return final_state;
  }
};

template <class Strategy>
an<Sentence> Poet::MakeSentenceWithStrategy(const WordGraph& graph,
                                            size_t total_length,
                                            const string& preceding_text) {
  map<int, typename Strategy::State> states;
  Strategy::Initiate(states[0]);
  for (const auto& sv : graph) {
    size_t start_pos = sv.first;
    if (states.find(start_pos) == states.end())
      continue;
    DLOG(INFO) << "start pos: " << start_pos;
    const auto& source_state = states[start_pos];
    const auto update = [this, &states, &sv, start_pos, total_length,
                         &preceding_text](const Line& candidate) {
      const string& context =
          candidate.empty() ? preceding_text : candidate.context();
      for (const auto& ev : sv.second) {
        size_t end_pos = ev.first;
        if (start_pos == 0 && end_pos == total_length)
          continue;  // exclude single word from the result
        DLOG(INFO) << "end pos: " << end_pos;
        bool is_rear = end_pos == total_length;
        auto& target_state = states[end_pos];
        // extend candidates with dict entries on a valid edge.
        const DictEntryList& entries = ev.second;
        for (const auto& entry : entries) {
          const size_t edits =
              candidate.correction_edits + entry->correction_distance;
          if (max_correction_edits_ && edits > max_correction_edits_) {
            ++over_budget_lines_;
            continue;
          }
          double weight = candidate.weight +
                          Grammar::Evaluate(context, entry->text, entry->weight,
                                            is_rear, grammar_.get());
          Line new_line{&candidate, entry.get(), end_pos, weight, 0, edits};
          Line& best = Strategy::BestLineToUpdate(target_state, new_line);
          if (best.empty() || compare_(best, new_line)) {
            DLOG(INFO) << "updated line ending at " << end_pos
                       << " with text: ..." << new_line.last_word()
                       << " weight: " << new_line.weight;
            best = new_line;
          }
        }
      }
    };
    Strategy::ForEachCandidate(source_state, compare_, update);
  }
  if (CorrStatsEnabled()) {
    for (const auto& state : states)
      beam_states_ += Strategy::StateSize(state.second);
  }
  auto found = states.find(total_length);
  if (found == states.end() || found->second.empty())
    return nullptr;
  const Line& best = Strategy::BestLineInState(found->second, compare_);
  auto sentence = New<Sentence>(language_);
  for (const auto* c : best.components()) {
    if (!c->entry)
      continue;
    sentence->Extend(*c->entry, c->end_pos, c->weight);
  }
  return sentence;
}

an<Sentence> Poet::MakeSentence(const WordGraph& graph,
                                size_t total_length,
                                const string& preceding_text) {
  over_budget_lines_ = 0;
  beam_states_ = 0;
  // 没有 grammar 但预算有限时也必须保留不同 correction_edits 的 Beam 状态。
  auto sentence = (grammar_ || max_correction_edits_)
                      ? MakeSentenceWithStrategy<BeamSearch>(
                            graph, total_length, preceding_text)
                      : MakeSentenceWithStrategy<DynamicProgramming>(
                            graph, total_length, preceding_text);
  PrintCorrectionStats();
  return sentence;
}

// Make `max_sentences` sentences using beam search and dp on word graph.
//
// There is no strategy because it unconditionally use grammar.
deque<an<Sentence>> Poet::MakeSentences(const WordGraph& graph,
                                        size_t total_length,
                                        const string& preceding_text,
                                        size_t max_sentences,
                                        double cutoff_threshold) {
  over_budget_lines_ = 0;
  beam_states_ = 0;
  size_t beam_width =
      max_sentences * 3;  // allow more possibilities during search
  using State = std::list<Line>;
  map<int, State> states;
  states[0].push_back(Line::kEmpty);
  for (const auto& sv : graph) {
    size_t start_pos = sv.first;
    if (states.find(start_pos) == states.end())
      continue;

    const auto& source_state = states[start_pos];
    for (const auto& ev : sv.second) {
      size_t end_pos = ev.first;
      if (start_pos == 0 && end_pos == total_length)
        continue;
      const DictEntryList& entries = ev.second;
      bool is_rear = end_pos == total_length;
      auto& target_state = states[end_pos];

      for (const auto& source_line : source_state) {
        const string& context =
            source_line.empty() ? preceding_text : source_line.context();
        for (const auto& entry : entries) {
          const size_t edits =
              source_line.correction_edits + entry->correction_distance;
          if (max_correction_edits_ && edits > max_correction_edits_) {
            ++over_budget_lines_;
            continue;
          }
          double weight = source_line.weight +
                          Grammar::Evaluate(context, entry->text, entry->weight,
                                            is_rear, grammar_.get());
          // A full beam keeps earlier ties. A line below this cutoff also
          // cannot improve any duplicate already in the beam.
          if (!target_state.empty() && target_state.size() == beam_width &&
              weight <= target_state.back().weight) {
            continue;
          }
          size_t new_hash = source_line.text_hash;
          for (char c : entry->text) {
            new_hash = new_hash * 31 + c;
          }
          Line new_line{&source_line, entry.get(), end_pos, weight, new_hash,
                        edits};

          // 文本相同但累计误按数不同的状态都保留，不能误删剩余预算不同的路径。
          auto dup = std::find_if(
              target_state.begin(), target_state.end(),
              [&](const Line& l) {
                return l.text_hash == new_line.text_hash &&
                       l.correction_edits == new_line.correction_edits;
              });
          if (dup != target_state.end()) {
            if (new_line.weight > dup->weight) {
              target_state.erase(dup);
            } else {
              continue;
            }
          }

          // insert in descending order of weight
          auto it = std::find_if(
              target_state.begin(), target_state.end(),
              [&](const Line& l) { return l.weight < new_line.weight; });
          target_state.insert(it, new_line);
          if (target_state.size() > beam_width)
            target_state.pop_back();
        }
      }
    }
  }
  if (CorrStatsEnabled()) {
    for (const auto& state : states)
      beam_states_ += state.second.size();
  }

  auto found = states.find(total_length);
  if (found == states.end() || found->second.empty()) {
    PrintCorrectionStats();
    return {};
  }

  deque<an<Sentence>> results;
  double last_weight;
  double acceleration = 1.0 - 1.0 / (double)max_sentences;
  auto iter = found->second.begin();
  for (size_t i = 0; iter != found->second.end() && i < max_sentences;
       ++i, ++iter) {
    const auto& candidate = *iter;
    double cur_weight = candidate.weight;
    if (i > 0) {
      // idea: if the current sentence is, on average, not too rare when
      // compared to last sentence, we should consider it too
      if (fabs(cur_weight - last_weight) / fabs(last_weight) >
          cutoff_threshold) {
        break;
      }
      // but don't deviate too far from the first weight by accelerating
      // the cutoff threshold. cutoff_threshold becomes
      // ~0.36*cutoff_threshold after N candidates are added.
      cutoff_threshold *= acceleration;
    }
    last_weight = cur_weight;
    auto sentence = New<Sentence>(language_);
    for (const auto* c : candidate.components()) {
      if (!c->entry)
        continue;
      sentence->Extend(*c->entry, c->end_pos, c->weight);
    }
    results.emplace_back(sentence);
  }
  PrintCorrectionStats();
  return results;
}

}  // namespace rime
