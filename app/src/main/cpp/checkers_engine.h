#ifndef THAIBOARD_CHECKERS_ENGINE_H
#define THAIBOARD_CHECKERS_ENGINE_H

#include <cstdint>
#include <string>
#include <vector>

namespace thaiboard {

enum class CheckersVariant : int {
    THAI_8X8 = 0,
    INTERNATIONAL_10X10 = 1,
    AMERICAN_8X8 = 2
};

// Piece values stored on board
constexpr int8_t EMPTY = 0;
constexpr int8_t WHITE_MAN = 1;
constexpr int8_t WHITE_KING = 2;
constexpr int8_t BLACK_MAN = -1;
constexpr int8_t BLACK_KING = -2;

struct CheckersRules {
    CheckersVariant variant = CheckersVariant::THAI_8X8;
    int boardSize = 8;
    bool flyingKing = true;
    bool kingLandImmediatelyBehind = true;   // True for Thai Checkers, False for International
    bool menCaptureBackward = false;         // False for Thai/American, True for International
    bool majorityRule = false;               // False for Thai/American, True for International
    bool immediateRemoval = true;            // True for Thai official rules, False for International
    bool stopPromotionMidJump = true;        // True for Thai/American, False for International
};

struct CheckersMove {
    std::vector<int> path;       // Sequence of square indices (row * size + col)
    std::vector<int> captured;   // Captured square indices in order
    bool promotes = false;
};

struct SearchLine {
    CheckersMove move;
    int scoreCp = 0;             // Positive = good for sideToMove
};

struct SearchResult {
    std::vector<SearchLine> topMoves;
    int completedDepth = 0;
    int64_t nodes = 0;
};

class CheckersBoard {
public:
    CheckersRules rules;
    int8_t cells[100]{};
    int sideToMove = 1;          // 1 = White (bottom, moves row--), -1 = Black (top, moves row++)

    explicit CheckersBoard(CheckersVariant variant = CheckersVariant::THAI_8X8);

    void resetInitial();
    bool loadFromCells(const int8_t* inputCells, int cellCount, int side, CheckersVariant variant,
                       bool overrideMajorityRule = false, bool immediateCaptureRemoval = true);

    static CheckersRules makeRules(CheckersVariant variant, bool overrideMajorityRule = false,
                                   bool immediateCaptureRemoval = true);

    std::vector<CheckersMove> generateLegalMoves() const;
    void applyMove(const CheckersMove& m);
    uint64_t computeHash() const;
    int evaluate(int perspective) const;
};

class CheckersSearcher {
public:
    SearchResult search(const CheckersBoard& rootBoard, int maxDepth, int timeLimitMs, int multiPv);
};

} // namespace thaiboard

#endif // THAIBOARD_CHECKERS_ENGINE_H
