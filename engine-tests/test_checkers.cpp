#include "checkers_engine.h"

#include <cassert>
#include <cstring>
#include <iostream>

using namespace thaiboard;

static int sq8(int r, int c) { return r * 8 + c; }
static int sq10(int r, int c) { return r * 10 + c; }

void testThaiInitialBoardAndQuietMoves() {
    CheckersBoard b(CheckersVariant::THAI_8X8);
    int wCount = 0, bCount = 0;
    for (int i = 0; i < 64; ++i) {
        if (b.cells[i] == WHITE_MAN) ++wCount;
        if (b.cells[i] == BLACK_MAN) ++bCount;
    }
    assert(wCount == 8);
    assert(bCount == 8);
    auto moves = b.generateLegalMoves();
    // Row 6 has 4 white men on cols 1,3,5,7 -> row 5 cols 0,2,4,6 -> 7 forward diagonal moves
    assert(moves.size() == 7);
    std::cout << "[PASS] testThaiInitialBoardAndQuietMoves\n";
}

void testThaiKingMustLandImmediatelyBehind() {
    CheckersBoard b(CheckersVariant::THAI_8X8);
    std::memset(b.cells, 0, sizeof(b.cells));
    // White king at (6, 1), Black man at (4, 3). Empty at (3, 4), (2, 5), (1, 6), (0, 7).
    b.cells[sq8(6, 1)] = WHITE_KING;
    b.cells[sq8(4, 3)] = BLACK_MAN;
    b.sideToMove = 1;

    auto moves = b.generateLegalMoves();
    // Compulsory capture: must land ONLY on (3, 4), NOT (2, 5) or (1, 6)!
    assert(moves.size() == 1);
    assert(moves[0].path.size() == 2);
    assert(moves[0].path[0] == sq8(6, 1));
    assert(moves[0].path[1] == sq8(3, 4));
    assert(moves[0].captured.size() == 1);
    assert(moves[0].captured[0] == sq8(4, 3));
    std::cout << "[PASS] testThaiKingMustLandImmediatelyBehind\n";
}

void testThaiKingMultiJumpWith180Turn() {
    CheckersBoard b(CheckersVariant::THAI_8X8);
    std::memset(b.cells, 0, sizeof(b.cells));
    // White king at (6, 1), Black man at (4, 3), another Black man at (5, 2) behind along the diagonal!
    // Actually from (6,1) jump over (4,3) -> land on (3,4).
    // Now put another Black man at (5,2) -> wait, from (3,4) along (-1/+1) back down-left (+1,-1) is (4,3) empty now! And (5,2) -> land (6,1)!
    b.cells[sq8(6, 1)] = WHITE_KING;
    b.cells[sq8(4, 3)] = BLACK_MAN;
    b.cells[sq8(5, 2)] = BLACK_MAN;
    b.sideToMove = 1;

    // Wait: from (6,1) looking toward (+1/-1) is (7,0) empty; toward (-1,+1): (5,2) is adjacent enemy!
    // Let's place White king at (7, 0) instead, so (6,1) is empty, (5,2) is Black? No, then (5,2) blocks (4,3).
    // Proper 180-degree test: King at (2, 5), Black at (4, 3) -> lands (5, 2), then another Black at (3, 4) was NOT there;
    // Wait: King at (5, 2), Black at (3, 4) -> jumps to (2, 5). Put second Black at (4, 3)? No, (4,3) was between (5,2) and (3,4).
    // Put King at (5, 0), Black1 at (3, 2) -> lands (2, 3), then Black2 at (4, 1) ->Wait: (4,1) is between (5,0) and (3,2).
    // True 180-degree after immediate removal:
    // White King at (1, 6), Black1 at (3, 4) -> lands (4, 3). Put Black2 at (1, 6)? No, White King started at (1, 6) which is now empty!
    // Put White King at (0, 7), Black1 at (2, 5) -> lands (3, 4). Put Black2 at (1, 6) -> Wait: (1,6) was between (0,7) and (2,5).
    // Only way for 180 turn without blocking initial path: Black2 is BEHIND the starting square!
    // i.e. King starts at (2, 5), Black1 at (4, 3) -> lands (5, 2), Black2 at (1, 6) -> lands (0, 7)!
    std::memset(b.cells, 0, sizeof(b.cells));
    b.cells[sq8(2, 5)] = WHITE_KING;
    b.cells[sq8(4, 3)] = BLACK_MAN;
    b.cells[sq8(1, 6)] = BLACK_MAN;
    b.sideToMove = 1;

    auto moves = b.generateLegalMoves();
    // Both 2-capture 180-degree sequences exist:
    // (2,5)->(5,2)->(0,7) and (2,5)->(0,7)->(5,2)
    bool foundForwardThenBack = false;
    bool foundBackThenForward = false;
    for (const auto& m : moves) {
        if (m.captured.size() == 2 && m.path.size() == 3 &&
            m.path[0] == sq8(2, 5) && m.path[1] == sq8(5, 2) && m.path[2] == sq8(0, 7)) {
            foundForwardThenBack = true;
        }
        if (m.captured.size() == 2 && m.path.size() == 3 &&
            m.path[0] == sq8(2, 5) && m.path[1] == sq8(0, 7) && m.path[2] == sq8(5, 2)) {
            foundBackThenForward = true;
        }
    }
    assert(foundForwardThenBack && foundBackThenForward);
    assert(moves.size() == 2);
    std::cout << "[PASS] testThaiKingMultiJumpWith180Turn\n";
}

void testThaiNoMajorityRule() {
    CheckersBoard b(CheckersVariant::THAI_8X8);
    std::memset(b.cells, 0, sizeof(b.cells));
    b.cells[sq8(5, 4)] = WHITE_MAN;
    b.cells[sq8(4, 3)] = BLACK_MAN; // Left branch: 1 capture -> (3,2)
    b.cells[sq8(4, 5)] = BLACK_MAN; // Right branch: 2 captures -> (3,6) -> (1,4)
    b.cells[sq8(2, 5)] = BLACK_MAN;
    b.sideToMove = 1;

    auto moves = b.generateLegalMoves();
    assert(moves.size() == 2);
    bool has1 = false, has2 = false;
    for (const auto& m : moves) {
        if (m.captured.size() == 1) has1 = true;
        if (m.captured.size() == 2) has2 = true;
    }
    assert(has1 && has2);
    std::cout << "[PASS] testThaiNoMajorityRule\n";
}

void testThaiManStopsOnPromotionMidJump() {
    CheckersBoard b(CheckersVariant::THAI_8X8);
    std::memset(b.cells, 0, sizeof(b.cells));
    b.cells[sq8(2, 1)] = WHITE_MAN;
    b.cells[sq8(1, 2)] = BLACK_MAN;
    b.cells[sq8(1, 4)] = BLACK_MAN; // Even if another black piece sits at (1,4), promoted man must stop at (0,3)
    b.sideToMove = 1;

    auto moves = b.generateLegalMoves();
    assert(moves.size() == 1);
    assert(moves[0].promotes == true);
    assert(moves[0].path.size() == 2);
    assert(moves[0].path[1] == sq8(0, 3));
    std::cout << "[PASS] testThaiManStopsOnPromotionMidJump\n";
}

void testInternationalMajorityAndKingGlide() {
    CheckersBoard b(CheckersVariant::INTERNATIONAL_10X10);
    assert(b.rules.boardSize == 10);
    int wCount = 0, bCount = 0;
    for (int i = 0; i < 100; ++i) {
        if (b.cells[i] == WHITE_MAN) ++wCount;
        if (b.cells[i] == BLACK_MAN) ++bCount;
    }
    assert(wCount == 20);
    assert(bCount == 20);

    // Majority rule test: man can capture 1 piece left, or 2 pieces right
    std::memset(b.cells, 0, sizeof(b.cells));
    b.cells[sq10(6, 5)] = WHITE_MAN;
    b.cells[sq10(5, 4)] = BLACK_MAN; // 1 cap -> (4, 3)
    b.cells[sq10(5, 6)] = BLACK_MAN; // 2 cap -> (4, 7) -> (3, 6) via (2, 5)? Wait: from (4,7) backwards-left or forward-left!
    b.cells[sq10(3, 6)] = BLACK_MAN; // (4,7) jumps (3,6) -> (2,5)
    b.sideToMove = 1;

    auto moves = b.generateLegalMoves();
    assert(moves.size() == 1);
    assert(moves[0].captured.size() == 2);
    assert(moves[0].path.back() == sq10(2, 5));
    std::cout << "[PASS] testInternationalMajorityAndKingGlide\n";
}

void testSearchFindsBestCapture() {
    CheckersBoard b(CheckersVariant::THAI_8X8);
    std::memset(b.cells, 0, sizeof(b.cells));
    b.cells[sq8(5, 2)] = WHITE_MAN;
    b.cells[sq8(4, 3)] = BLACK_MAN;
    b.cells[sq8(2, 5)] = BLACK_MAN;
    b.cells[sq8(7, 0)] = WHITE_MAN;
    b.cells[sq8(0, 1)] = BLACK_MAN;
    b.sideToMove = 1;

    CheckersSearcher searcher;
    SearchResult res = searcher.search(b, 6, 400, 3);
    assert(!res.topMoves.empty());
    assert(res.completedDepth >= 2);
    assert(res.topMoves[0].move.captured.size() == 2);
    assert(res.topMoves[0].move.path.front() == sq8(5, 2));
    assert(res.topMoves[0].move.path.back() == sq8(1, 6));
    std::cout << "[PASS] testSearchFindsBestCapture (depth=" << res.completedDepth
              << ", nodes=" << res.nodes << ")\n";
}

int main() {
    testThaiInitialBoardAndQuietMoves();
    testThaiKingMustLandImmediatelyBehind();
    testThaiKingMultiJumpWith180Turn();
    testThaiNoMajorityRule();
    testThaiManStopsOnPromotionMidJump();
    testInternationalMajorityAndKingGlide();
    testSearchFindsBestCapture();
    std::cout << "All C++ Checkers Engine tests PASSED!\n";
    return 0;
}
