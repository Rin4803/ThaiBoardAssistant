#include <jni.h>
#include <sstream>
#include <string>
#include <vector>

#include "checkers_engine.h"

using namespace thaiboard;

namespace {

CheckersVariant toVariant(int code) {
    switch (code) {
        case 1: return CheckersVariant::INTERNATIONAL_10X10;
        case 2: return CheckersVariant::AMERICAN_8X8;
        case 0:
        default: return CheckersVariant::THAI_8X8;
    }
}

std::string serializeMoves(const std::vector<CheckersMove>& moves) {
    std::ostringstream oss;
    for (size_t i = 0; i < moves.size(); ++i) {
        if (i > 0) oss << ";";
        const auto& m = moves[i];
        for (size_t p = 0; p < m.path.size(); ++p) {
            if (p > 0) oss << ",";
            oss << m.path[p];
        }
        oss << "|" << (m.promotes ? 1 : 0) << "|";
        for (size_t c = 0; c < m.captured.size(); ++c) {
            if (c > 0) oss << ",";
            oss << m.captured[c];
        }
    }
    return oss.str();
}

} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_thaiboard_assistant_engine_CheckersNativeEngine_nativeSearch(
    JNIEnv* env,
    jobject /*thiz*/,
    jintArray cellsArray,
    jint sideToMove,
    jint variantCode,
    jint maxDepth,
    jint timeLimitMs,
    jint multiPv,
    jboolean overrideMajorityRule,
    jboolean immediateCaptureRemoval
) {
    jsize len = env->GetArrayLength(cellsArray);
    std::vector<jint> raw(len);
    env->GetIntArrayRegion(cellsArray, 0, len, raw.data());

    std::vector<int8_t> cells(len);
    for (jsize i = 0; i < len; ++i) {
        cells[i] = static_cast<int8_t>(raw[i]);
    }

    CheckersBoard board;
    if (!board.loadFromCells(cells.data(), len, sideToMove, toVariant(variantCode),
                             overrideMajorityRule == JNI_TRUE,
                             immediateCaptureRemoval == JNI_TRUE)) {
        return env->NewStringUTF("ERR");
    }

    CheckersSearcher searcher;
    SearchResult res = searcher.search(board, maxDepth, timeLimitMs, multiPv);

    // Format: depth|nodes|line1;line2...
    // Each line: scoreCp:promotes:sq1,sq2,...:cap1,cap2,...
    std::ostringstream oss;
    oss << res.completedDepth << "|" << res.nodes << "|";
    for (size_t i = 0; i < res.topMoves.size(); ++i) {
        if (i > 0) oss << ";";
        const auto& line = res.topMoves[i];
        oss << line.scoreCp << ":" << (line.move.promotes ? 1 : 0) << ":";
        for (size_t p = 0; p < line.move.path.size(); ++p) {
            if (p > 0) oss << ",";
            oss << line.move.path[p];
        }
        oss << ":";
        for (size_t c = 0; c < line.move.captured.size(); ++c) {
            if (c > 0) oss << ",";
            oss << line.move.captured[c];
        }
    }
    return env->NewStringUTF(oss.str().c_str());
}

JNIEXPORT jstring JNICALL
Java_com_thaiboard_assistant_engine_CheckersNativeEngine_nativeLegalMoves(
    JNIEnv* env,
    jobject /*thiz*/,
    jintArray cellsArray,
    jint sideToMove,
    jint variantCode,
    jboolean overrideMajorityRule,
    jboolean immediateCaptureRemoval
) {
    jsize len = env->GetArrayLength(cellsArray);
    std::vector<jint> raw(len);
    env->GetIntArrayRegion(cellsArray, 0, len, raw.data());

    std::vector<int8_t> cells(len);
    for (jsize i = 0; i < len; ++i) {
        cells[i] = static_cast<int8_t>(raw[i]);
    }

    CheckersBoard board;
    if (!board.loadFromCells(cells.data(), len, sideToMove, toVariant(variantCode),
                             overrideMajorityRule == JNI_TRUE,
                             immediateCaptureRemoval == JNI_TRUE)) {
        return env->NewStringUTF("");
    }

    auto moves = board.generateLegalMoves();
    return env->NewStringUTF(serializeMoves(moves).c_str());
}

} // extern "C"
