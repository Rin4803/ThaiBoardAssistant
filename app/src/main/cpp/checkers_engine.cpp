#include "checkers_engine.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <utility>

namespace thaiboard {

namespace {

constexpr int INF_SCORE = 100000;
constexpr int WIN_SCORE = 30000;

struct ZobristTable {
    uint64_t pieceKeys[100][5]{};
    uint64_t sideKey = 0;
    uint64_t variantKeys[4]{};
    std::once_flag initialization;

    static uint64_t splitmix64(uint64_t& x) {
        uint64_t z = (x += 0x9e3779b97f4a7c15ULL);
        z = (z ^ (z >> 30)) * 0xbf58476d1ce4e5b9ULL;
        z = (z ^ (z >> 27)) * 0x94d049bb133111ebULL;
        return z ^ (z >> 31);
    }

    void init() {
        std::call_once(initialization, [this] {
            uint64_t seed = 0x20261202ABCD1234ULL;
            for (int sq = 0; sq < 100; ++sq) {
                for (int p = 0; p < 5; ++p) {
                    pieceKeys[sq][p] = splitmix64(seed);
                }
            }
            sideKey = splitmix64(seed);
            for (int v = 0; v < 4; ++v) {
                variantKeys[v] = splitmix64(seed);
            }
        });
    }

    static int pieceIndex(int8_t piece) {
        switch (piece) {
            case BLACK_KING: return 0;
            case BLACK_MAN:  return 1;
            case EMPTY:      return 2;
            case WHITE_MAN:  return 3;
            case WHITE_KING: return 4;
            default:         return 2;
        }
    }
};

ZobristTable gZobrist;

inline bool isDarkSquare(int r, int c) {
    return ((r + c) & 1) == 1;
}

inline bool isOwnPiece(int8_t piece, int side) {
    return (piece * side) > 0;
}

inline bool isEnemyPiece(int8_t piece, int side) {
    return (piece * side) < 0;
}

inline bool isKing(int8_t piece) {
    return piece == WHITE_KING || piece == BLACK_KING;
}

inline bool isPromotionRow(int r, int side, int size) {
    return (side == 1 && r == 0) || (side == -1 && r == size - 1);
}

void searchCaptures(
    CheckersBoard& board,
    int r,
    int c,
    int8_t movingPiece,
    int side,
    std::vector<int>& path,
    std::vector<int>& captured,
    bool capturedMask[100],
    std::vector<CheckersMove>& outMoves
) {
    const int size = board.rules.boardSize;
    const bool king = isKing(movingPiece);
    const int forwardDr = (side == 1) ? -1 : 1;
    bool foundNextCapture = false;

    const int dirs[4][2] = {{-1, -1}, {-1, 1}, {1, -1}, {1, 1}};

    for (int d = 0; d < 4; ++d) {
        int dr = dirs[d][0];
        int dc = dirs[d][1];

        if (!king) {
            if (!board.rules.menCaptureBackward && dr != forwardDr) {
                continue;
            }
            int er = r + dr;
            int ec = c + dc;
            int lr = r + 2 * dr;
            int lc = c + 2 * dc;

            if (lr < 0 || lr >= size || lc < 0 || lc >= size) continue;
            int eSq = er * size + ec;
            int lSq = lr * size + lc;

            if (isEnemyPiece(board.cells[eSq], side) && !capturedMask[eSq] &&
                board.cells[lSq] == EMPTY && !capturedMask[lSq]) {
                foundNextCapture = true;

                int8_t savedEnemy = board.cells[eSq];
                if (board.rules.immediateRemoval) {
                    board.cells[eSq] = EMPTY;
                }
                capturedMask[eSq] = true;
                path.push_back(lSq);
                captured.push_back(eSq);

                bool reachedBackRank = isPromotionRow(lr, side, size);
                if (reachedBackRank && board.rules.stopPromotionMidJump) {
                    CheckersMove m;
                    m.path = path;
                    m.captured = captured;
                    m.promotes = true;
                    outMoves.push_back(std::move(m));
                } else {
                    searchCaptures(board, lr, lc, movingPiece, side, path, captured, capturedMask, outMoves);
                }

                captured.pop_back();
                path.pop_back();
                capturedMask[eSq] = false;
                if (board.rules.immediateRemoval) {
                    board.cells[eSq] = savedEnemy;
                }
            }
        } else if (board.rules.flyingKing) {
            // Flying king (Thai or International)
            int step = 1;
            while (true) {
                int cr = r + step * dr;
                int cc = c + step * dc;
                if (cr < 0 || cr >= size || cc < 0 || cc >= size) break;
                int cSq = cr * size + cc;

                // With immediate removal (Thai checkers), a previously captured
                // piece becomes an empty traversable square. The mask must still
                // prevent landing on or capturing that square, but it must not
                // block a flying king from crossing it on a later jump.
                if (board.cells[cSq] == EMPTY) {
                    ++step;
                    continue;
                }

                if (isEnemyPiece(board.cells[cSq], side) && !capturedMask[cSq]) {
                    int eSq = cSq;
                    int8_t savedEnemy = board.cells[eSq];

                    // Look at landing squares behind eSq
                    int landStep = 1;
                    while (true) {
                        int lr = cr + landStep * dr;
                        int lc = cc + landStep * dc;
                        if (lr < 0 || lr >= size || lc < 0 || lc >= size) break;
                        int lSq = lr * size + lc;
                        if (board.cells[lSq] != EMPTY || capturedMask[lSq]) break;

                        foundNextCapture = true;
                        if (board.rules.immediateRemoval) {
                            board.cells[eSq] = EMPTY;
                        }
                        capturedMask[eSq] = true;
                        path.push_back(lSq);
                        captured.push_back(eSq);

                        searchCaptures(board, lr, lc, movingPiece, side, path, captured, capturedMask, outMoves);

                        captured.pop_back();
                        path.pop_back();
                        capturedMask[eSq] = false;
                        if (board.rules.immediateRemoval) {
                            board.cells[eSq] = savedEnemy;
                        }

                        if (board.rules.kingLandImmediatelyBehind) {
                            break; // Thai Checkers: must land on very first empty square behind
                        }
                        ++landStep;
                    }
                }
                break; // Blocked by own piece, captured piece, or finished enemy jump
            }
        } else {
            // Non-flying king (American Checkers)
            int er = r + dr;
            int ec = c + dc;
            int lr = r + 2 * dr;
            int lc = c + 2 * dc;
            if (lr < 0 || lr >= size || lc < 0 || lc >= size) continue;
            int eSq = er * size + ec;
            int lSq = lr * size + lc;
            if (isEnemyPiece(board.cells[eSq], side) && !capturedMask[eSq] &&
                board.cells[lSq] == EMPTY && !capturedMask[lSq]) {
                foundNextCapture = true;
                int8_t savedEnemy = board.cells[eSq];
                if (board.rules.immediateRemoval) {
                    board.cells[eSq] = EMPTY;
                }
                capturedMask[eSq] = true;
                path.push_back(lSq);
                captured.push_back(eSq);

                searchCaptures(board, lr, lc, movingPiece, side, path, captured, capturedMask, outMoves);

                captured.pop_back();
                path.pop_back();
                capturedMask[eSq] = false;
                if (board.rules.immediateRemoval) {
                    board.cells[eSq] = savedEnemy;
                }
            }
        }
    }

    if (!foundNextCapture && !captured.empty()) {
        CheckersMove m;
        m.path = path;
        m.captured = captured;
        int endSq = path.back();
        int endRow = endSq / size;
        m.promotes = (!king && isPromotionRow(endRow, side, size));
        outMoves.push_back(std::move(m));
    }
}

enum TTFlag : uint8_t {
    TT_EXACT = 0,
    TT_LOWER = 1,
    TT_UPPER = 2
};

struct TTEntry {
    uint64_t key = 0;
    int16_t score = 0;
    int8_t depth = -1;
    uint8_t flag = TT_EXACT;
    int16_t bestFrom = -1;
    int16_t bestTo = -1;
};

constexpr size_t TT_SIZE = 1 << 18; // 262,144 entries

struct SearchContext {
    std::vector<TTEntry> tt;
    std::chrono::steady_clock::time_point deadline;
    bool timedOut = false;
    int64_t nodes = 0;

    SearchContext() : tt(TT_SIZE) {}

    void checkTime() {
        if ((nodes & 1023) == 0) {
            if (std::chrono::steady_clock::now() >= deadline) {
                timedOut = true;
            }
        }
    }
};

void orderMoves(std::vector<CheckersMove>& moves, const TTEntry* ttEntry, int boardSize) {
    std::sort(moves.begin(), moves.end(), [&](const CheckersMove& a, const CheckersMove& b) {
        bool aTT = ttEntry && a.path.front() == ttEntry->bestFrom && a.path.back() == ttEntry->bestTo;
        bool bTT = ttEntry && b.path.front() == ttEntry->bestFrom && b.path.back() == ttEntry->bestTo;
        if (aTT != bTT) return aTT > bTT;

        if (a.captured.size() != b.captured.size()) {
            return a.captured.size() > b.captured.size();
        }
        if (a.promotes != b.promotes) {
            return a.promotes > b.promotes;
        }
        int aToC = a.path.back() % boardSize;
        int bToC = b.path.back() % boardSize;
        int mid = boardSize / 2;
        int aCenter = std::abs(aToC * 2 - (boardSize - 1));
        int bCenter = std::abs(bToC * 2 - (boardSize - 1));
        (void)mid;
        return aCenter < bCenter;
    });
}

int quiesce(CheckersBoard& board, int alpha, int beta, int qPly, SearchContext& ctx) {
    ++ctx.nodes;
    ctx.checkTime();
    if (ctx.timedOut) return 0;

    int standPat = board.evaluate(board.sideToMove);
    if (qPly >= 12) return standPat;

    std::vector<CheckersMove> moves = board.generateLegalMoves();
    if (moves.empty()) {
        return -WIN_SCORE + qPly;
    }

    // Only extend if forced capture exists
    if (moves[0].captured.empty()) {
        return standPat;
    }

    if (standPat >= beta) return beta;
    if (standPat > alpha) alpha = standPat;

    orderMoves(moves, nullptr, board.rules.boardSize);
    for (const auto& m : moves) {
        CheckersBoard next = board;
        next.applyMove(m);
        int score = -quiesce(next, -beta, -alpha, qPly + 1, ctx);
        if (ctx.timedOut) return 0;
        if (score >= beta) return beta;
        if (score > alpha) alpha = score;
    }
    return alpha;
}

int alphaBeta(CheckersBoard& board, int depth, int alpha, int beta, int ply, SearchContext& ctx) {
    ++ctx.nodes;
    ctx.checkTime();
    if (ctx.timedOut) return 0;

    uint64_t key = board.computeHash();
    TTEntry& slot = ctx.tt[key & (TT_SIZE - 1)];
    const TTEntry* hit = nullptr;

    if (slot.key == key && slot.depth >= 0) {
        hit = &slot;
        if (slot.depth >= depth && ply > 0) {
            int ttScore = slot.score;
            if (ttScore > WIN_SCORE - 500) ttScore -= ply;
            if (ttScore < -WIN_SCORE + 500) ttScore += ply;
            if (slot.flag == TT_EXACT) return ttScore;
            if (slot.flag == TT_LOWER && ttScore >= beta) return ttScore;
            if (slot.flag == TT_UPPER && ttScore <= alpha) return ttScore;
        }
    }

    if (depth <= 0) {
        return quiesce(board, alpha, beta, 0, ctx);
    }

    std::vector<CheckersMove> moves = board.generateLegalMoves();
    if (moves.empty()) {
        return -WIN_SCORE + ply;
    }

    // Single forced capture move extension in Thai/International Checkers
    int nextDepth = (moves.size() == 1 && !moves[0].captured.empty() && ply < 24) ? depth : depth - 1;

    orderMoves(moves, hit, board.rules.boardSize);

    int origAlpha = alpha;
    int bestScore = -INF_SCORE;
    CheckersMove bestMove = moves[0];

    for (const auto& m : moves) {
        CheckersBoard next = board;
        next.applyMove(m);
        int score = -alphaBeta(next, nextDepth, -beta, -alpha, ply + 1, ctx);
        if (ctx.timedOut) return 0;

        if (score > bestScore) {
            bestScore = score;
            bestMove = m;
        }
        if (score > alpha) {
            alpha = score;
        }
        if (alpha >= beta) {
            break;
        }
    }

    int storedScore = bestScore;
    if (storedScore > WIN_SCORE - 500) storedScore += ply;
    if (storedScore < -WIN_SCORE + 500) storedScore -= ply;

    slot.key = key;
    slot.depth = static_cast<int8_t>(std::min(depth, 120));
    slot.score = static_cast<int16_t>(std::clamp(storedScore, -WIN_SCORE - 100, WIN_SCORE + 100));
    slot.bestFrom = static_cast<int16_t>(bestMove.path.front());
    slot.bestTo = static_cast<int16_t>(bestMove.path.back());
    if (bestScore <= origAlpha) {
        slot.flag = TT_UPPER;
    } else if (bestScore >= beta) {
        slot.flag = TT_LOWER;
    } else {
        slot.flag = TT_EXACT;
    }

    return bestScore;
}

} // namespace

CheckersRules CheckersBoard::makeRules(CheckersVariant variant, bool overrideMajorityRule,
                                       bool immediateCaptureRemoval) {
    CheckersRules r;
    r.variant = variant;
    switch (variant) {
        case CheckersVariant::THAI_8X8:
            r.boardSize = 8;
            r.flyingKing = true;
            r.kingLandImmediatelyBehind = true;
            r.menCaptureBackward = false;
            r.majorityRule = overrideMajorityRule;
            r.immediateRemoval = immediateCaptureRemoval;
            r.stopPromotionMidJump = true;
            break;
        case CheckersVariant::INTERNATIONAL_10X10:
            r.boardSize = 10;
            r.flyingKing = true;
            r.kingLandImmediatelyBehind = false;
            r.menCaptureBackward = true;
            r.majorityRule = true;
            r.immediateRemoval = false;
            r.stopPromotionMidJump = false;
            break;
        case CheckersVariant::AMERICAN_8X8:
            r.boardSize = 8;
            r.flyingKing = false;
            r.kingLandImmediatelyBehind = true;
            r.menCaptureBackward = false;
            r.majorityRule = false;
            r.immediateRemoval = false;
            r.stopPromotionMidJump = true;
            break;
    }
    return r;
}

CheckersBoard::CheckersBoard(CheckersVariant variant) {
    gZobrist.init();
    rules = makeRules(variant);
    resetInitial();
}

void CheckersBoard::resetInitial() {
    std::memset(cells, 0, sizeof(cells));
    sideToMove = 1;
    const int n = rules.boardSize;
    int rowsPerSide = 2;
    if (rules.variant == CheckersVariant::INTERNATIONAL_10X10) {
        rowsPerSide = 4;
    } else if (rules.variant == CheckersVariant::AMERICAN_8X8) {
        rowsPerSide = 3;
    }
    for (int r = 0; r < n; ++r) {
        for (int c = 0; c < n; ++c) {
            if (!isDarkSquare(r, c)) continue;
            if (r < rowsPerSide) {
                cells[r * n + c] = BLACK_MAN;
            } else if (r >= n - rowsPerSide) {
                cells[r * n + c] = WHITE_MAN;
            }
        }
    }
}

bool CheckersBoard::loadFromCells(const int8_t* inputCells, int cellCount, int side,
                                  CheckersVariant variant, bool overrideMajorityRule,
                                  bool immediateCaptureRemoval) {
    rules = makeRules(variant, overrideMajorityRule, immediateCaptureRemoval);
    int expected = rules.boardSize * rules.boardSize;
    if (cellCount != expected || (side != 1 && side != -1)) {
        return false;
    }
    std::memset(cells, 0, sizeof(cells));
    for (int i = 0; i < expected; ++i) {
        int8_t v = inputCells[i];
        if (v < -2 || v > 2) v = 0;
        cells[i] = v;
    }
    sideToMove = side;
    return true;
}

std::vector<CheckersMove> CheckersBoard::generateLegalMoves() const {
    const int size = rules.boardSize;
    std::vector<CheckersMove> captures;
    CheckersBoard mutableBoard = *this;

    // 1. Search all captures first (compulsory capture rule)
    for (int r = 0; r < size; ++r) {
        for (int c = 0; c < size; ++c) {
            int sq = r * size + c;
            int8_t piece = mutableBoard.cells[sq];
            if (!isOwnPiece(piece, sideToMove)) continue;

            mutableBoard.cells[sq] = EMPTY;
            std::vector<int> path = {sq};
            std::vector<int> captured;
            bool capturedMask[100]{};
            searchCaptures(mutableBoard, r, c, piece, sideToMove, path, captured, capturedMask, captures);
            mutableBoard.cells[sq] = piece;
        }
    }

    if (!captures.empty()) {
        if (rules.majorityRule) {
            size_t maxCap = 0;
            for (const auto& m : captures) {
                if (m.captured.size() > maxCap) maxCap = m.captured.size();
            }
            captures.erase(
                std::remove_if(captures.begin(), captures.end(),
                               [maxCap](const CheckersMove& m) { return m.captured.size() < maxCap; }),
                captures.end()
            );
        }
        return captures;
    }

    // 2. No captures available: generate quiet moves
    std::vector<CheckersMove> quiets;
    const int forwardDr = (sideToMove == 1) ? -1 : 1;
    const int dirs[4][2] = {{-1, -1}, {-1, 1}, {1, -1}, {1, 1}};

    for (int r = 0; r < size; ++r) {
        for (int c = 0; c < size; ++c) {
            int sq = r * size + c;
            int8_t piece = cells[sq];
            if (!isOwnPiece(piece, sideToMove)) continue;

            bool king = isKing(piece);
            if (!king) {
                for (int dc : {-1, 1}) {
                    int nr = r + forwardDr;
                    int nc = c + dc;
                    if (nr < 0 || nr >= size || nc < 0 || nc >= size) continue;
                    int nSq = nr * size + nc;
                    if (cells[nSq] == EMPTY) {
                        CheckersMove m;
                        m.path = {sq, nSq};
                        m.promotes = isPromotionRow(nr, sideToMove, size);
                        quiets.push_back(std::move(m));
                    }
                }
            } else if (rules.flyingKing) {
                for (int d = 0; d < 4; ++d) {
                    int dr = dirs[d][0];
                    int dc = dirs[d][1];
                    int step = 1;
                    while (true) {
                        int nr = r + step * dr;
                        int nc = c + step * dc;
                        if (nr < 0 || nr >= size || nc < 0 || nc >= size) break;
                        int nSq = nr * size + nc;
                        if (cells[nSq] != EMPTY) break;
                        CheckersMove m;
                        m.path = {sq, nSq};
                        quiets.push_back(std::move(m));
                        ++step;
                    }
                }
            } else {
                for (int d = 0; d < 4; ++d) {
                    int nr = r + dirs[d][0];
                    int nc = c + dirs[d][1];
                    if (nr < 0 || nr >= size || nc < 0 || nc >= size) continue;
                    int nSq = nr * size + nc;
                    if (cells[nSq] == EMPTY) {
                        CheckersMove m;
                        m.path = {sq, nSq};
                        quiets.push_back(std::move(m));
                    }
                }
            }
        }
    }

    return quiets;
}

void CheckersBoard::applyMove(const CheckersMove& m) {
    if (m.path.size() < 2) return;
    int fromSq = m.path.front();
    int toSq = m.path.back();
    int8_t piece = cells[fromSq];
    cells[fromSq] = EMPTY;

    for (int capSq : m.captured) {
        cells[capSq] = EMPTY;
    }

    if (m.promotes) {
        piece = (piece > 0) ? WHITE_KING : BLACK_KING;
    }
    cells[toSq] = piece;
    sideToMove = -sideToMove;
}

uint64_t CheckersBoard::computeHash() const {
    uint64_t h = gZobrist.variantKeys[static_cast<int>(rules.variant) & 3];
    const int n = rules.boardSize * rules.boardSize;
    for (int i = 0; i < n; ++i) {
        h ^= gZobrist.pieceKeys[i][ZobristTable::pieceIndex(cells[i])];
    }
    if (sideToMove == -1) h ^= gZobrist.sideKey;
    return h;
}

int CheckersBoard::evaluate(int perspective) const {
    const int size = rules.boardSize;
    const int kingVal = (rules.variant == CheckersVariant::AMERICAN_8X8) ? 185 : 320;
    const int manVal = 100;

    int whiteScore = 0;
    int blackScore = 0;
    int whitePieces = 0;
    int blackPieces = 0;

    for (int r = 0; r < size; ++r) {
        for (int c = 0; c < size; ++c) {
            int8_t p = cells[r * size + c];
            if (p == EMPTY) continue;

            int centerBonus = (size - 1) - std::abs(c * 2 - (size - 1));
            if (p > 0) {
                ++whitePieces;
                if (p == WHITE_MAN) {
                    int adv = (size - 1 - r);
                    int backGuard = (r == size - 1) ? 12 : 0;
                    whiteScore += manVal + adv * 6 + centerBonus * 3 + backGuard;
                } else {
                    int mainDiagBonus = (r + c == size - 1 || r == c) ? 14 : 0;
                    int kingCenter = (size - 1) - std::abs(r * 2 - (size - 1));
                    whiteScore += kingVal + (centerBonus + kingCenter) * 4 + mainDiagBonus;
                }
            } else {
                ++blackPieces;
                if (p == BLACK_MAN) {
                    int adv = r;
                    int backGuard = (r == 0) ? 12 : 0;
                    blackScore += manVal + adv * 6 + centerBonus * 3 + backGuard;
                } else {
                    int mainDiagBonus = (r + c == size - 1 || r == c) ? 14 : 0;
                    int kingCenter = (size - 1) - std::abs(r * 2 - (size - 1));
                    blackScore += kingVal + (centerBonus + kingCenter) * 4 + mainDiagBonus;
                }
            }
        }
    }

    if (whitePieces == 0) return (perspective == 1) ? -WIN_SCORE : WIN_SCORE;
    if (blackPieces == 0) return (perspective == -1) ? -WIN_SCORE : WIN_SCORE;

    int diff = whiteScore - blackScore;
    return (perspective == 1) ? diff : -diff;
}

SearchResult CheckersSearcher::search(const CheckersBoard& rootBoard, int maxDepth, int timeLimitMs, int multiPv) {
    SearchResult result;
    std::vector<CheckersMove> legalMoves = rootBoard.generateLegalMoves();
    if (legalMoves.empty()) {
        return result;
    }

    int clampedMaxDepth = std::clamp(maxDepth, 1, 20);
    int clampedMultiPv = std::clamp(multiPv, 1, 3);
    int clampedTimeMs = std::clamp(timeLimitMs, 50, 10000);

    SearchContext ctx;
    ctx.deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(clampedTimeMs);

    // Initialize fallback line at depth 1
    std::vector<SearchLine> bestLines;
    bestLines.reserve(legalMoves.size());
    for (const auto& m : legalMoves) {
        SearchLine line;
        line.move = m;
        line.scoreCp = 0;
        bestLines.push_back(std::move(line));
    }

    for (int depth = 1; depth <= clampedMaxDepth; ++depth) {
        std::vector<SearchLine> currentLines;
        currentLines.reserve(legalMoves.size());
        bool aborted = false;

        // Order root moves by previous iteration's scores
        for (size_t i = 0; i < bestLines.size(); ++i) {
            CheckersBoard next = rootBoard;
            next.applyMove(bestLines[i].move);
            int score = -alphaBeta(next, depth - 1, -INF_SCORE, INF_SCORE, 1, ctx);
            if (ctx.timedOut) {
                aborted = true;
                break;
            }
            SearchLine line;
            line.move = bestLines[i].move;
            line.scoreCp = score;
            currentLines.push_back(std::move(line));
        }

        if (aborted) {
            break;
        }

        std::stable_sort(currentLines.begin(), currentLines.end(), [](const SearchLine& a, const SearchLine& b) {
            return a.scoreCp > b.scoreCp;
        });

        bestLines = std::move(currentLines);
        result.completedDepth = depth;

        if (std::abs(bestLines[0].scoreCp) >= WIN_SCORE - 100 && depth >= 3) {
            break; // Found forced win/loss
        }
    }

    result.nodes = ctx.nodes;
    int take = std::min<int>(clampedMultiPv, static_cast<int>(bestLines.size()));
    for (int i = 0; i < take; ++i) {
        result.topMoves.push_back(bestLines[i]);
    }
    return result;
}

} // namespace thaiboard
