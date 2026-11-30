#ifndef NATIVE_LIB
#define NATIVE_LIB

#include <jni.h>
#include <string>
#include <algorithm>
#include <cmath>

#include "native-lib.h"
#include "logging.h"

#if defined(__ARM_NEON) || defined(__ARM_NEON__)

#include <arm_neon.h>

#define USE_NEON 1
#else
#define USE_NEON 0
#endif

using namespace std;
using namespace cv;


static jobject createMatchResult(JNIEnv *env, jdouble value, jint x, jint y, jint width, jint height) {
    auto resultClass = (jclass) env->FindClass("top/bogey/touch_tool/utils/MatchResult");
    jmethodID mid = env->GetMethodID(resultClass, "<init>", "(DIIII)V");
    jobject result = env->NewObject(resultClass, mid, value, x, y, width, height);
    return result;
}

// 带模板缩放比例的匹配结果
static jobject createMatchResult(JNIEnv *env, jdouble value, jint x, jint y, jint width, jint height, jfloat scale) {
    auto resultClass = (jclass) env->FindClass("top/bogey/touch_tool/utils/MatchResult");
    jmethodID mid = env->GetMethodID(resultClass, "<init>", "(DIIIIF)V");
    jobject result = env->NewObject(resultClass, mid, value, x, y, width, height, scale);
    return result;
}

// 模板缩放后允许的最小边长，缩得太小已没有匹配意义
static const int MIN_TEMPLATE_SIDE = 8;

// 模板是否接近纯色：纯色模板在归一化相关系数下无定义（窗口方差为 0），必须改用平方差
static bool is_flat_template(const Mat &tmpl) {
    Mat gray;
    if (tmpl.channels() == 3) cvtColor(tmpl, gray, COLOR_BGR2GRAY);
    else if (tmpl.channels() == 4) cvtColor(tmpl, gray, COLOR_BGRA2GRAY);
    else gray = tmpl;

    Scalar mean, stddev;
    meanStdDev(gray, mean, stddev);
    return stddev[0] < 1.0;
}

// 平方差法的相似度映射：1 - 归一化均方根差，与相关系数方法的相似度语义统一
static double sqdiff_to_similarity(double sqdiff, double samples) {
    if (samples <= 0) return 0.0;
    double rmse = sqrt(std::max(0.0, sqdiff) / samples);
    return 1.0 - rmse / 255.0;
}

// OpenCV 在窗口方差为 0 时会算出 NaN/Inf，这里清洗成最差分数并截断越界值
static void sanitize_scores(Mat &result) {
    for (int y = 0; y < result.rows; ++y) {
        float *row = result.ptr<float>(y);
        for (int x = 0; x < result.cols; ++x) {
            float v = row[x];
            if (std::isnan(v) || std::isinf(v)) row[x] = -1.0f;
            else if (v > 1.0f) row[x] = 1.0f;
            else if (v < -1.0f) row[x] = -1.0f;
        }
    }
}

static float calculateIoU(const Rect &a, const Rect &b) {
    int inner_x1 = max(a.x, b.x);
    int inner_y1 = max(a.y, b.y);
    int inner_x2 = min(a.x + a.width, b.x + b.width);
    int inner_y2 = min(a.y + a.height, b.y + b.height);

    int inner_w = max(0, inner_x2 - inner_x1);
    int inner_h = max(0, inner_y2 - inner_y1);

    int inner_area = inner_w * inner_h;
    int all_area = a.area() + b.area() - inner_area;
    if (all_area <= 0) return 0.0f;
    return inner_area * 1.0f / all_area;
}

// 相交面积占较小框的比例：跨尺度去重时框大小不同，只用 IoU 会漏抑制
static float calculateOverlapRatio(const Rect &a, const Rect &b) {
    int inner_x1 = max(a.x, b.x);
    int inner_y1 = max(a.y, b.y);
    int inner_x2 = min(a.x + a.width, b.x + b.width);
    int inner_y2 = min(a.y + a.height, b.y + b.height);

    int inner_w = max(0, inner_x2 - inner_x1);
    int inner_h = max(0, inner_y2 - inner_y1);

    int min_area = min(a.area(), b.area());
    if (min_area <= 0) return 0.0f;
    return inner_w * inner_h * 1.0f / min_area;
}

struct MatchCandidate {
    Rect rect;
    float score;
    // 产生该候选的模板缩放比例，1.0 表示原尺寸
    float scale;
};

// 单次模板匹配
// srcBgr/tmplBgr 为 3 声道 BGR；tmplMask 为空表示模板完全不透明
// downsample: 整体降采样倍数（兼容旧「两倍/四倍」语义）；scale: 模板缩放比例（多尺度搜索）
// scoreThreshold <= 0 时只取最佳点，否则收集所有达到阈值的点
static bool matchOnce(const Mat &srcBgr, const Mat &tmplBgr, const Mat &tmplMask,
                      int downsample, double scale, bool canny, double scoreThreshold,
                      vector<MatchCandidate> &out) {
    if (srcBgr.empty() || tmplBgr.empty()) return false;
    if (downsample < 1) downsample = 1;
    if (scale <= 0) return false;

    Mat src = srcBgr;
    Mat tmpl = tmplBgr;
    Mat mask = tmplMask;

    // 整体降采样：图和模板一起缩，坐标最后再乘回去
    if (downsample > 1) {
        double factor = 1.0 / downsample;
        resize(src, src, Size(), factor, factor, INTER_AREA);
        resize(tmpl, tmpl, Size(), factor, factor, INTER_AREA);
        if (!mask.empty()) {
            resize(mask, mask, tmpl.size(), 0, 0, INTER_NEAREST);
            cv::threshold(mask, mask, 127, 255, THRESH_BINARY);
        }
    }

    // 模板缩放：只缩模板，目标图保持原分辨率，结果坐标即原图坐标
    if (fabs(scale - 1.0) > 1e-3) {
        Mat scaled;
        resize(tmpl, scaled, Size(), scale, scale, scale < 1.0 ? INTER_AREA : INTER_LINEAR);
        tmpl = scaled;
        if (!mask.empty()) {
            resize(mask, mask, tmpl.size(), 0, 0, INTER_NEAREST);
            cv::threshold(mask, mask, 127, 255, THRESH_BINARY);
        }
    }

    if (tmpl.cols < MIN_TEMPLATE_SIDE || tmpl.rows < MIN_TEMPLATE_SIDE) return false;
    if (tmpl.cols > src.cols || tmpl.rows > src.rows) return false;

    Mat srcWork = src;
    Mat tmplWork = tmpl;

    if (canny) {
        Mat srcGray, tmplGray;
        cvtColor(src, srcGray, COLOR_BGR2GRAY);
        cvtColor(tmpl, tmplGray, COLOR_BGR2GRAY);
        Canny(srcGray, srcWork, 50, 150);
        Canny(tmplGray, tmplWork, 50, 150);
        // 边缘模板没有透明度概念
        mask.release();
    }

    // 透明掩码只被 TM_SQDIFF / TM_CCORR_NORMED 支持；纯色模板走平方差
    bool useSqDiff = !mask.empty() || is_flat_template(tmplWork);
    int method = useSqDiff ? TM_SQDIFF : TM_CCOEFF_NORMED;

    Mat result;
    if (!mask.empty()) matchTemplate(srcWork, tmplWork, result, method, mask);
    else matchTemplate(srcWork, tmplWork, result, method);
    if (result.empty()) return false;

    int channels = srcWork.channels();
    // 平方差的样本数：像素数 × 通道数；有掩码时只统计参与比较的像素
    double samples = (double) tmplWork.cols * tmplWork.rows * channels;
    if (!mask.empty()) samples = (double) countNonZero(mask) * channels;
    if (useSqDiff && samples <= 0) return false;

    if (!useSqDiff) sanitize_scores(result);

    // 结果框按整体降采样倍数换算回原图坐标
    auto toRect = [&](int x, int y) -> Rect {
        return Rect(x * downsample, y * downsample, tmplWork.cols * downsample, tmplWork.rows * downsample);
    };

    if (scoreThreshold <= 0) {
        double minValue, maxValue;
        Point minLoc, maxLoc;
        minMaxLoc(result, &minValue, &maxValue, &minLoc, &maxLoc);

        double score = useSqDiff ? sqdiff_to_similarity(minValue, samples) : maxValue;
        Point loc = useSqDiff ? minLoc : maxLoc;
        out.push_back({toRect(loc.x, loc.y), (float) score, (float) scale});
        return true;
    }

    for (int y = 0; y < result.rows; ++y) {
        const float *row = result.ptr<float>(y);
        for (int x = 0; x < result.cols; ++x) {
            double score = useSqDiff ? sqdiff_to_similarity(row[x], samples) : row[x];
            if (score >= scoreThreshold) out.push_back({toRect(x, y), (float) score, (float) scale});
        }
    }
    return true;
}

// 跨尺度、跨位置的去重 + 按分数降序 + 数量截断
static vector<MatchCandidate> suppressOverlapping(vector<MatchCandidate> candidates, int limit) {
    sort(candidates.begin(), candidates.end(), [](const MatchCandidate &a, const MatchCandidate &b) {
        return a.score > b.score;
    });

    vector<bool> suppressed(candidates.size(), false);
    vector<MatchCandidate> result;
    const float iouThreshold = 0.5;
    const float overlapThreshold = 0.6;

    for (int i = 0; i < candidates.size(); ++i) {
        if (suppressed[i]) continue;
        if (limit > 0 && (int) result.size() >= limit) break;

        result.push_back(candidates[i]);

        for (int j = i + 1; j < candidates.size(); ++j) {
            if (suppressed[j]) continue;
            const Rect &a = candidates[i].rect;
            const Rect &b = candidates[j].rect;
            // 同尺寸用 IoU；尺寸不同用相交面积占比，避免同一目标在不同尺度各留一条
            if (calculateIoU(a, b) > iouThreshold || calculateOverlapRatio(a, b) > overlapThreshold) {
                suppressed[j] = true;
            }
        }
    }
    return result;
}

// 统一入口：先取图（模板保留 alpha 作掩码），再按给定比例逐个匹配
static bool collectCandidates(JNIEnv *env, jobject bitmap, jobject temp, jint downsample, jdoubleArray scales,
                              jboolean canny, jdouble scoreThreshold, vector<MatchCandidate> &candidates) {
    Mat src = bitmap_to_cv_mat(env, bitmap);
    if (src.empty()) return false;

    Mat mask;
    Mat tmpl = bitmap_to_cv_mat_with_mask(env, temp, mask);
    if (tmpl.empty()) return false;

    // 通道对齐：统一成 3 声道（灰度模板补齐为 BGR）
    if (tmpl.channels() == 1) cvtColor(tmpl, tmpl, COLOR_GRAY2BGR);

    vector<double> scaleList;
    if (scales != nullptr) {
        int size = env->GetArrayLength(scales);
        jdouble *data = env->GetDoubleArrayElements(scales, nullptr);
        for (int i = 0; i < size; ++i) scaleList.push_back(data[i]);
        env->ReleaseDoubleArrayElements(scales, data, JNI_ABORT);
    }
    if (scaleList.empty()) scaleList.push_back(1.0);

    for (double scale : scaleList) {
        vector<MatchCandidate> current;
        matchOnce(src, tmpl, mask, downsample, scale, canny, scoreThreshold, current);
        candidates.insert(candidates.end(), current.begin(), current.end());
    }
    return true;
}

// 结果列表构造：调用方负责逐项 add
static jobject newMatchResultList(JNIEnv *env, jclass &listCls) {
    listCls = env->FindClass("java/util/ArrayList");
    jmethodID listInit = env->GetMethodID(listCls, "<init>", "()V");
    return env->NewObject(listCls, listInit);
}

static jobject createMatchResultList(JNIEnv *env, const vector<MatchCandidate> &candidates, jint similarity) {
    jclass listCls;
    jobject listObj = newMatchResultList(env, listCls);

    double threshold = clamp(100, 1, similarity) / 100.0;
    vector<MatchCandidate> result = suppressOverlapping(candidates, 100);
    jmethodID listAdd = env->GetMethodID(listCls, "add", "(Ljava/lang/Object;)Z");

    for (auto &item : result) {
        if (item.score < threshold) continue;
        jobject object = createMatchResult(env, item.score, item.rect.x, item.rect.y, item.rect.width, item.rect.height, item.scale);
        env->CallBooleanMethod(listObj, listAdd, object);
        env->DeleteLocalRef(object);
    }
    return listObj;
}

extern "C" JNIEXPORT jobject JNICALL
Java_top_bogey_touch_1tool_utils_DisplayUtil_nativeMatchTemplate(JNIEnv *env, jclass clazz, jobject bitmap, jobject temp, jint downsample, jdoubleArray scales, jboolean canny) {
    vector<MatchCandidate> candidates;
    if (!collectCandidates(env, bitmap, temp, downsample, scales, canny, 0, candidates) || candidates.empty()) {
        return createMatchResult(env, 0, 0, 0, 0, 0, 1.0f);
    }

    // 多点搜索里取分数最高的一处
    auto best = max_element(candidates.begin(), candidates.end(), [](const MatchCandidate &a, const MatchCandidate &b) {
        return a.score < b.score;
    });
    const Rect &rect = best->rect;
    return createMatchResult(env, best->score, rect.x, rect.y, rect.width, rect.height, best->scale);
}

extern "C" JNIEXPORT jobject JNICALL
Java_top_bogey_touch_1tool_utils_DisplayUtil_nativeMatchAllTemplate(JNIEnv *env, jclass clazz, jobject bitmap, jobject temp, jint similarity, jint downsample, jdoubleArray scales, jboolean canny) {
    double threshold = clamp(100, 1, similarity) / 100.0;
    vector<MatchCandidate> candidates;
    if (!collectCandidates(env, bitmap, temp, downsample, scales, canny, threshold, candidates)) {
        jclass listCls;
        return newMatchResultList(env, listCls);
    }
    return createMatchResultList(env, candidates, similarity);
}

// ---------------------------------------------------------------- 金字塔匹配（B10）

// 在指定层上按候选点局部精化：ROI 取候选框周围 1.5 倍模板窗口
static bool refineAtLevel(const Mat &srcLevel, const Mat &tmplLevel, const Mat &maskLevel,
                          const Rect &candidate, bool canny, MatchCandidate &out) {
    int expandW = max(tmplLevel.cols / 2, 8);
    int expandH = max(tmplLevel.rows / 2, 8);

    Rect bounds(0, 0, srcLevel.cols, srcLevel.rows);
    Rect roi(candidate.x - expandW, candidate.y - expandH,
             candidate.width + expandW * 2, candidate.height + expandH * 2);
    roi &= bounds;
    if (roi.width < tmplLevel.cols || roi.height < tmplLevel.rows) return false;

    Mat srcRoi = srcLevel(roi).clone();

    vector<MatchCandidate> local;
    if (!matchOnce(srcRoi, tmplLevel, maskLevel, 1, 1.0, canny, 0, local) || local.empty()) return false;

    out = local[0];
    out.rect.x += roi.x;
    out.rect.y += roi.y;
    return true;
}

// 顶层弱阈值粗搜：取前若干个峰值当作候选池
static void collectPyramidSeeds(const Mat &result, const Rect &tmplSize, double weakThreshold,
                                int maxSeeds, vector<Rect> &seeds) {
    for (int y = 0; y < result.rows && (int) seeds.size() < maxSeeds; ++y) {
        const float *row = result.ptr<float>(y);
        for (int x = 0; x < result.cols && (int) seeds.size() < maxSeeds; ++x) {
            if (row[x] < weakThreshold) continue;
            bool overlap = false;
            for (const Rect &seed : seeds) {
                if (calculateIoU(seed, Rect(x, y, tmplSize.width, tmplSize.height)) > 0.5f) {
                    overlap = true;
                    break;
                }
            }
            if (!overlap) seeds.push_back(Rect(x, y, tmplSize.width, tmplSize.height));
        }
    }
}

// 金字塔搜索：顶层粗搜候选 → 逐层在 1.5 倍窗口内精化 → 原分辨率定案
static bool pyramidMatch(const Mat &srcBgr, const Mat &tmplBgr, const Mat &tmplMask, double scale,
                         bool canny, int maxLevel, double strictThreshold, int seedLimit,
                         vector<MatchCandidate> &out) {
    if (srcBgr.empty() || tmplBgr.empty() || scale <= 0) return false;

    Mat tmpl;
    resize(tmplBgr, tmpl, Size(), scale, scale, scale < 1.0 ? INTER_AREA : INTER_LINEAR);
    if (tmpl.cols < MIN_TEMPLATE_SIDE || tmpl.rows < MIN_TEMPLATE_SIDE) return false;

    // 自动选层：源图和模板短边都够大才继续往上一层
    int level = 0;
    int maxAllowed = max(0, min(maxLevel, 6));
    while (level < maxAllowed) {
        double factor = 1.0 / (1 << (level + 1));
        int nextSrcShort = (int) (min(srcBgr.cols, srcBgr.rows) * factor);
        int nextTmplShort = (int) (min(tmpl.cols, tmpl.rows) * factor);
        if (nextSrcShort < 64 || nextTmplShort < 2) break;
        level++;
    }

    Mat srcLevel = srcBgr;
    Mat tmplLevel = tmpl;
    for (int i = 0; i < level; ++i) {
        resize(srcLevel, srcLevel, Size(), 0.5, 0.5, INTER_AREA);
    }
    if (level > 0) {
        double factor = 1.0 / (1 << level);
        resize(tmpl, tmplLevel, Size(), factor, factor, INTER_AREA);
    }
    if (tmplLevel.cols < 2 || tmplLevel.rows < 2) return false;
    if (tmplLevel.cols > srcLevel.cols || tmplLevel.rows > srcLevel.rows) return false;

    // 顶层粗搜：与单点匹配同一套方法选择
    Mat tmplWork = tmplLevel;
    Mat srcWork = srcLevel;
    Mat mask = tmplMask;
    if (!mask.empty()) {
        resize(mask, mask, tmplLevel.size(), 0, 0, INTER_NEAREST);
        cv::threshold(mask, mask, 127, 255, THRESH_BINARY);
    }
    if (canny) {
        Mat srcGray, tmplGray;
        cvtColor(srcLevel, srcGray, COLOR_BGR2GRAY);
        cvtColor(tmplLevel, tmplGray, COLOR_BGR2GRAY);
        Canny(srcGray, srcWork, 50, 150);
        Canny(tmplGray, tmplWork, 50, 150);
        mask.release();
    }

    bool useSqDiff = !mask.empty() || is_flat_template(tmplWork);
    Mat result;
    if (!mask.empty()) matchTemplate(srcWork, tmplWork, result, TM_SQDIFF, mask);
    else matchTemplate(srcWork, tmplWork, result, useSqDiff ? TM_SQDIFF : TM_CCOEFF_NORMED);
    if (result.empty()) return false;

    double samples = (double) tmplWork.cols * tmplWork.rows * srcWork.channels();
    if (!mask.empty()) samples = (double) countNonZero(mask) * srcWork.channels();
    if (useSqDiff && samples <= 0) return false;

    if (!useSqDiff) sanitize_scores(result);
    else {
        // 平方差先整体映射成相似度，顶层才方便用统一弱阈值剪枝
        for (int y = 0; y < result.rows; ++y) {
            float *row = result.ptr<float>(y);
            for (int x = 0; x < result.cols; ++x) {
                row[x] = (float) sqdiff_to_similarity(row[x], samples);
            }
        }
    }

    double weakThreshold = max(0.4, strictThreshold - 0.25);
    vector<Rect> seeds;
    collectPyramidSeeds(result, Rect(0, 0, tmplWork.cols, tmplWork.rows), weakThreshold, seedLimit, seeds);
    if (seeds.empty()) return false;

    // 逐层精化：把候选坐标映射到下一层并局部重搜
    Mat levelSrc = srcLevel;
    for (int current = level; current >= 0; --current) {
        if (current < level) {
            // 上一层的图放大回本层（用更细的原图而不是插值）
            levelSrc = srcBgr;
            for (int i = 0; i < current; ++i) resize(levelSrc, levelSrc, Size(), 0.5, 0.5, INTER_AREA);
        }
        double factor = 1.0 / (1 << current);
        Mat tmplAtLevel;
        resize(tmpl, tmplAtLevel, Size(), factor, factor, INTER_AREA);
        Mat maskAtLevel = tmplMask;
        if (!maskAtLevel.empty()) {
            resize(maskAtLevel, maskAtLevel, tmplAtLevel.size(), 0, 0, INTER_NEAREST);
            cv::threshold(maskAtLevel, maskAtLevel, 127, 255, THRESH_BINARY);
        }

        vector<Rect> refinedSeeds;
        for (const Rect &seed : seeds) {
            MatchCandidate candidate;
            // 顶层候选已是本层坐标，跨层时才换算
            Rect atLevel = current == level ? seed
                                            : Rect(seed.x * 2, seed.y * 2, seed.width * 2, seed.height * 2);
            if (refineAtLevel(levelSrc, tmplAtLevel, maskAtLevel, atLevel, canny, candidate)) {
                refinedSeeds.push_back(candidate.rect);
                if (current == 0) out.push_back(candidate);
            }
        }
        if (refinedSeeds.empty()) break;
        seeds = refinedSeeds;
    }

    // 原分辨率按严格阈值定案
    vector<MatchCandidate> filtered;
    for (auto &candidate : out) {
        if (candidate.score >= strictThreshold) filtered.push_back(candidate);
    }
    out = filtered;
    return !out.empty();
}

extern "C" JNIEXPORT jobject JNICALL
Java_top_bogey_touch_1tool_utils_DisplayUtil_nativeMatchAllTemplatePyramid(JNIEnv *env, jclass clazz, jobject bitmap, jobject temp, jint similarity, jdoubleArray scales, jboolean canny, jint maxLevel) {
    jclass listCls;
    jobject listObj = newMatchResultList(env, listCls);

    Mat src = bitmap_to_cv_mat(env, bitmap);
    if (src.empty()) return listObj;
    Mat mask;
    Mat tmpl = bitmap_to_cv_mat_with_mask(env, temp, mask);
    if (tmpl.empty()) return listObj;
    if (tmpl.channels() == 1) cvtColor(tmpl, tmpl, COLOR_GRAY2BGR);

    vector<double> scaleList;
    if (scales != nullptr) {
        int size = env->GetArrayLength(scales);
        jdouble *data = env->GetDoubleArrayElements(scales, nullptr);
        for (int i = 0; i < size; ++i) scaleList.push_back(data[i]);
        env->ReleaseDoubleArrayElements(scales, data, JNI_ABORT);
    }
    if (scaleList.empty()) scaleList.push_back(1.0);

    double strictThreshold = clamp(100, 1, similarity) / 100.0;
    vector<MatchCandidate> candidates;
    for (double scale : scaleList) {
        vector<MatchCandidate> current;
        pyramidMatch(src, tmpl, mask, scale, canny, maxLevel, strictThreshold, 16, current);
        candidates.insert(candidates.end(), current.begin(), current.end());
    }

    vector<MatchCandidate> result = suppressOverlapping(std::move(candidates), 100);
    jmethodID listAdd = env->GetMethodID(listCls, "add", "(Ljava/lang/Object;)Z");
    for (auto &item : result) {
        if (item.score < strictThreshold) continue;
        jobject object = createMatchResult(env, item.score, item.rect.x, item.rect.y, item.rect.width, item.rect.height, item.scale);
        env->CallBooleanMethod(listObj, listAdd, object);
        env->DeleteLocalRef(object);
    }
    return listObj;
}

// ---------------------------------------------------------------- 多点找色（B11）

// 单点颜色差：通道平均绝对差
static inline int channelDiff(const Vec3b &bgr, int r, int g, int b) {
    return (abs((int) bgr[0] - b) + abs((int) bgr[1] - g) + abs((int) bgr[2] - r)) / 3;
}

extern "C" JNIEXPORT jobject JNICALL
Java_top_bogey_touch_1tool_utils_DisplayUtil_nativeFindMultiColors(JNIEnv *env, jclass clazz, jobject bitmap, jintArray colors, jintArray offsets, jint threshold, jint limit) {
    jclass listCls;
    jobject listObj = newMatchResultList(env, listCls);

    Mat src = bitmap_to_cv_mat(env, bitmap);
    if (src.empty()) return listObj;

    int colorCount = env->GetArrayLength(colors);
    if (colorCount <= 0) return listObj;
    jint *colorData = env->GetIntArrayElements(colors, JNI_FALSE);
    jint *offsetData = env->GetIntArrayElements(offsets, JNI_FALSE);

    int tol = max(0, min(threshold, 255));
    int cap = limit <= 0 ? 200 : limit;

    // 首色候选：用 inRange 圈出首色的全部可能位置
    int first = colorData[0];
    int fr = (first >> 16) & 0xFF, fg = (first >> 8) & 0xFF, fb = first & 0xFF;
    Mat firstMask;
    inRange(src, Scalar(max(fb - tol, 0), max(fg - tol, 0), max(fr - tol, 0)),
            Scalar(min(fb + tol, 255), min(fg + tol, 255), min(fr + tol, 255)), firstMask);

    int candidateCount = countNonZero(firstMask);
    Mat candidates = firstMask;
    // 候选过多时按偏移做一次掩码平移预筛，减少逐点校验量
    if (candidateCount > 4096) {
        for (int i = 1; i < colorCount; ++i) {
            int dx = offsetData[(i - 1) * 2];
            int dy = offsetData[(i - 1) * 2 + 1];
            int color = colorData[i];
            int r = (color >> 16) & 0xFF, g = (color >> 8) & 0xFF, b = color & 0xFF;
            Mat colorMask;
            inRange(src, Scalar(max(b - tol, 0), max(g - tol, 0), max(r - tol, 0)),
                    Scalar(min(b + tol, 255), min(g + tol, 255), min(r + tol, 255)), colorMask);
            Mat shifted = Mat::zeros(candidates.size(), CV_8UC1);
            Mat transform = (Mat_<double>(2, 3) << 1, 0, -dx, 0, 1, -dy);
            warpAffine(colorMask, shifted, transform, candidates.size(), INTER_NEAREST, BORDER_CONSTANT, Scalar(0));
            bitwise_and(candidates, shifted, candidates);
        }
    }

    int width = src.cols, height = src.rows;
    int found = 0;
    jmethodID listAdd = env->GetMethodID(listCls, "add", "(Ljava/lang/Object;)Z");

    for (int y = 0; y < candidates.rows && found < cap; ++y) {
        const uchar *rowPtr = candidates.ptr<uchar>(y);
        for (int x = 0; x < candidates.cols && found < cap; ++x) {
            if (rowPtr[x] == 0) continue;

            bool matched = true;
            for (int i = 0; i < colorCount; ++i) {
                int dx = i == 0 ? 0 : offsetData[(i - 1) * 2];
                int dy = i == 0 ? 0 : offsetData[(i - 1) * 2 + 1];
                int px = x + dx, py = y + dy;
                if (px < 0 || py < 0 || px >= width || py >= height) {
                    matched = false;
                    break;
                }
                int color = colorData[i];
                if (channelDiff(src.at<Vec3b>(py, px), (color >> 16) & 0xFF, (color >> 8) & 0xFF, color & 0xFF) > tol) {
                    matched = false;
                    break;
                }
            }
            if (!matched) continue;

            // 结果框取整个点阵的外接框，点击/裁剪时正好落在图案上
            int minX = 0, minY = 0, maxX = 0, maxY = 0;
            for (int i = 1; i < colorCount; ++i) {
                int dx = offsetData[(i - 1) * 2];
                int dy = offsetData[(i - 1) * 2 + 1];
                minX = min(minX, dx);
                minY = min(minY, dy);
                maxX = max(maxX, dx);
                maxY = max(maxY, dy);
            }
            int locX = x + minX, locY = y + minY;
            int rectW = maxX - minX + 1, rectH = maxY - minY + 1;

            jobject object = createMatchResult(env, 1.0, locX, locY, rectW, rectH, 1.0f);
            env->CallBooleanMethod(listObj, listAdd, object);
            env->DeleteLocalRef(object);
            found++;
        }
    }

    env->ReleaseIntArrayElements(colors, colorData, JNI_ABORT);
    env->ReleaseIntArrayElements(offsets, offsetData, JNI_ABORT);
    return listObj;
}

static float calculateBoxScore(const vector<Point> &contour, const Mat &probMap, const Mat &binary) {
    float min_x = contour[0].x, max_x = contour[0].x;
    float min_y = contour[0].y, max_y = contour[0].y;
    for (const auto &pt: contour) {
        min_x = min(min_x, static_cast<float>(pt.x));
        max_x = max(max_x, static_cast<float>(pt.x));
        min_y = min(min_y, static_cast<float>(pt.y));
        max_y = max(max_y, static_cast<float>(pt.y));
    }

    int x_start = max(0, static_cast<int>(min_x));
    int x_end = min(probMap.cols - 1, static_cast<int>(max_x));
    int y_start = max(0, static_cast<int>(min_y));
    int y_end = min(probMap.rows - 1, static_cast<int>(max_y));

    float box_score = 0.0f;
    int count = 0;
    for (int py = y_start; py <= y_end; ++py) {
        const float *prob_ptr = probMap.ptr<float>(py);
        const uchar *bin_ptr = binary.ptr<uchar>(py);
        for (int px = x_start; px <= x_end; ++px) {
            if (bin_ptr[px] > 0) {
                box_score += prob_ptr[px];
                ++count;
            }
        }
    }

    return (count > 0) ? (box_score / count) : 0.0f;
}

#ifdef USE_NEON

static void ArgmaxNeon8(const float *__restrict__ data, int size, int &max_idx, float &max_val) {
    if (size < 16) {
        max_idx = 0;
        max_val = data[0];
        for (int i = 1; i < size; ++i) {
            if (data[i] > max_val) {
                max_val = data[i];
                max_idx = i;
            }
        }
        return;
    }

    float32x4_t v_max = vld1q_f32(data);
    int32x4_t v_idx = {0, 1, 2, 3};
    int32x4_t v_max_idx = v_idx;
    const int32x4_t v_four = vdupq_n_s32(4);

    int i = 4;
    for (; i + 4 <= size; i += 4) {
        float32x4_t v_curr = vld1q_f32(data + i);
        v_idx = vaddq_s32(v_idx, v_four);

        uint32x4_t cmp = vcgtq_f32(v_curr, v_max);
        v_max = vbslq_f32(cmp, v_curr, v_max);
        v_max_idx = vbslq_s32(cmp, v_idx, v_max_idx);
    }

    float max_vals[4];
    int32_t max_idxs[4];
    vst1q_f32(max_vals, v_max);
    vst1q_s32(max_idxs, v_max_idx);

    max_val = max_vals[0];
    max_idx = max_idxs[0];
    for (int j = 1; j < 4; ++j) {
        if (max_vals[j] > max_val) {
            max_val = max_vals[j];
            max_idx = max_idxs[j];
        }
    }

    for (; i < size; ++i) {
        if (data[i] > max_val) {
            max_val = data[i];
            max_idx = i;
        }
    }
}

#endif

struct OcrRecInput {
    vector<float> input;
    int index;
    float x;
    float y;
    int left;
    int top;
    int right;
    int bottom;
};

extern "C" JNIEXPORT jobject JNICALL
Java_top_bogey_touch_1tool_utils_DisplayUtil_nativeMatchColor(JNIEnv *env, jclass clazz, jobject bitmap, jintArray rgb, jint similarity) {
    Mat src = bitmap_to_cv_mat(env, bitmap);

    jclass listCls = env->FindClass("java/util/ArrayList");
    jmethodID listInit = env->GetMethodID(listCls, "<init>", "()V");
    jobject listObj = env->NewObject(listCls, listInit);

    if (src.empty()) return listObj;

    cvtColor(src, src, COLOR_BGR2HSV);
    GaussianBlur(src, src, Size(5, 5), 0);

    jint *rgbColor = env->GetIntArrayElements(rgb, JNI_FALSE);
    Mat bgr = Mat(1, 1, CV_8UC3, Vec3b(rgbColor[2], rgbColor[1], rgbColor[0]));
    Mat hsv;
    cvtColor(bgr, hsv, COLOR_BGR2HSV);
    Vec3b hsvColor = hsv.at<Vec3b>(0, 0);

    int similar = clamp(100, 1, similarity);
    double diff = 1 - (similar / 100.0);

    double tolH = 180 * diff;
    double tolSV = 255 * diff;

    double lowH = hsvColor[0] - tolH;
    double highH = hsvColor[0] + tolH;
    double lowS = max(0.0, hsvColor[1] - tolSV);
    double highS = min(255.0, hsvColor[1] + tolSV);
    double lowV = max(0.0, hsvColor[2] - tolSV);
    double highV = min(255.0, hsvColor[2] + tolSV);

    Mat mask;
    if (lowH >= 0 && highH <= 180) {
        inRange(src, Scalar(lowH, lowS, lowV), Scalar(highH, highS, highV), mask);
    } else {
        mask = Mat::zeros(src.size(), CV_8UC1);

        // 非环绕部分
        double nLowH = max(0.0, lowH);
        double nHighH = min(180.0, highH);
        if (nLowH < nHighH) {
            Mat temp;
            inRange(src, Scalar(nLowH, lowS, lowV), Scalar(nHighH, highS, highV), temp);
            mask |= temp;
        }

        // 环绕部分
        if (lowH < 0) {
            Mat temp;
            inRange(src, Scalar(180 + lowH, lowS, lowV), Scalar(180, highS, highV), temp);
            mask |= temp;
        }
        if (highH > 180) {
            Mat temp;
            inRange(src, Scalar(0, lowS, lowV), Scalar(highH - 180, highS, highV), temp);
            mask |= temp;
        }
    }

    Mat kernel = getStructuringElement(MORPH_RECT, Size(3, 3));
    morphologyEx(mask, mask, MORPH_OPEN, kernel);

    vector<vector<Point> > contours;
    findContours(mask, contours, RETR_EXTERNAL, CHAIN_APPROX_SIMPLE);

    jmethodID listAdd = env->GetMethodID(listCls, "add", "(Ljava/lang/Object;)Z");

    for (auto &contour: contours) {
        double area = contourArea(contour);
        if (area > 100) {
            Rect r = boundingRect(contour);
            jobject item = createMatchResult(env, area, r.x, r.y, r.width, r.height);
            env->CallBooleanMethod(listObj, listAdd, item);
            env->DeleteLocalRef(item);
        }
    }

    src.release();
    env->ReleaseIntArrayElements(rgb, rgbColor, 0);
    return listObj;
}

extern "C"
JNIEXPORT jobjectArray JNICALL
Java_top_bogey_touch_1tool_bean_save_model_OcrModel_detPostProcess(JNIEnv *env, jclass clazz, jobject bitmap, jfloatArray prob_map, jint width, jint height, jintArray widths, jfloatArray letter_box_info, jfloat det_threshold, jfloat box_score, jfloat unclip_ratio) {

    Mat src = bitmap_to_cv_mat(env, bitmap, COLOR_RGBA2RGB);

    vector<int> padWidths = jintarray_to_int_vector(env, widths);
    vector<float> letterBoxInfo = jfloatarray_to_float_vector(env, letter_box_info);

    // 参数由 OcrModelConfig 传入，调用方已兜底默认值（0.1 / 0.3 / 1.5）
    float binaryThreshold = det_threshold > 0 ? det_threshold : 0.1f;
    float minBoxScore = box_score > 0 ? box_score : 0.3f;
    float unclip = unclip_ratio > 0 ? unclip_ratio : 1.5f;

    jfloat *probMapPtr = env->GetFloatArrayElements(prob_map, JNI_FALSE);
    Mat probMap(height, width, CV_32FC1, probMapPtr);

    // 检测结果归一化
    double minVal, maxVal;
    minMaxLoc(probMap, &minVal, &maxVal);
    if (minVal < -0.5 || maxVal > 1.5) {
        exp(-probMap, probMap);
        probMap = 1.0 / (1.0 + probMap);
    }

    // 二值化
    Mat binary;
    threshold(probMap, binary, binaryThreshold, 255, THRESH_BINARY);
    binary.convertTo(binary, CV_8U);

    // 获取外接矩形
    vector<vector<Point>> contours;
    findContours(binary, contours, RETR_EXTERNAL, CHAIN_APPROX_SIMPLE);

    vector<OcrRecInput> inputs;
    // 筛选
    for (auto &contour: contours) {
        if (contour.size() < 4 || contourArea(contour) < 4) continue;

        RotatedRect box = minAreaRect(contour);
        if (box.size.width < 1 || box.size.height < 1) continue;

        float score = calculateBoxScore(contour, probMap, binary);
        if (score < minBoxScore) continue;

        // unclip
        float area = box.size.width * box.size.height;
        float perimeter = 2 * (box.size.width + box.size.height);
        if (perimeter > 1e-6f) {
            float distance = area * unclip / perimeter;
            box.size.width += distance * 2.f;
            box.size.height += distance * 2.f;
        }

        box.center.x = (box.center.x - letterBoxInfo[1]) / letterBoxInfo[0];
        box.center.y = (box.center.y - letterBoxInfo[2]) / letterBoxInfo[0];
        box.size.width = box.size.width / letterBoxInfo[0];
        box.size.height = box.size.height / letterBoxInfo[0];
        if (box.size.width * box.size.height < 50) continue;
        LOGD("detPostProcess", "box: %.2f %.2f %.2f %.2f", box.center.x, box.center.y, box.size.width, box.size.height);

        Rect boundRect = box.boundingRect();
        int left = boundRect.x;
        int top = boundRect.y;
        int right = boundRect.x + boundRect.width;
        int bottom = boundRect.y + boundRect.height;
        LOGD("detPostProcess", "box: %d, %d, %d, %d", left, top, right, bottom);

        Point2f pts[4];
        box.points(pts);
        Point2f tl, tr, br, bl;

        sort(pts, pts + 4, [](const Point2f &a, const Point2f &b) {
            return a.y < b.y;
        });
        if (pts[0].x < pts[1].x) {
            tl = pts[0];
            tr = pts[1];
        } else {
            tl = pts[1];
            tr = pts[0];
        }

        if (pts[2].x < pts[3].x) {
            bl = pts[2];
            br = pts[3];
        } else {
            bl = pts[3];
            br = pts[2];
        }
        pts[0] = tl;
        pts[1] = tr;
        pts[2] = br;
        pts[3] = bl;

        float w = (norm(tr - tl) + norm(br - bl)) * 0.5f;
        float h = (norm(bl - tl) + norm(br - tr)) * 0.5f;

        int maxWidth = padWidths[padWidths.size() - 1];

        int cropHeight = 48;
        int cropWidth = clamp(static_cast<int>(w * cropHeight / h), 1, maxWidth);
        LOGD("detPostProcess", "cropWidth: %d, cropHeight: %d", cropWidth, cropHeight);

        Point2f dst[4] = {
                Point2f(0, 0),
                Point2f(cropWidth - 1, 0),
                Point2f(cropWidth - 1, cropHeight - 1),
                Point2f(0, cropHeight - 1)
        };
        Mat M = getPerspectiveTransform(pts, dst);

        Mat crop;
        warpPerspective(src, crop, M, Size(cropWidth, cropHeight), INTER_LINEAR, BORDER_REPLICATE);

        int index = padWidths.size() - 1;
        for (int i = 0; i < padWidths.size(); ++i) {
            if (cropWidth <= padWidths[i]) {
                index = i;
                break;
            }
        }
        int realWidth = padWidths[index];
        if (realWidth < cropWidth) continue;

        Mat pad(cropHeight, realWidth, CV_32FC3, Scalar(0, 0, 0));
        crop.convertTo(pad(Rect(0, 0, crop.cols, crop.rows)), CV_32FC3, 1.0 / 255);

        vector<float> input(realWidth * cropHeight * 3);
        memcpy(input.data(), pad.data, input.size() * sizeof(float));
        inputs.push_back({std::move(input), index, box.center.x, box.center.y, left, top, right, bottom});
    }

    jclass inputCls = env->FindClass("top/bogey/touch_tool/bean/save/model/OcrRecInput");
    jmethodID ctor = env->GetMethodID(inputCls, "<init>", "([FIFFIIII)V");

    jobjectArray result = env->NewObjectArray(inputs.size(), inputCls, nullptr);

    for (int i = 0; i < inputs.size(); ++i) {
        OcrRecInput &input = inputs[i];

        jfloatArray inputData = cpp_array_to_jfloatarray(env, input.input.data(), input.input.size());
        jobject item = env->NewObject(inputCls, ctor, inputData, input.index, input.x, input.y, input.left, input.top, input.right, input.bottom);
        env->SetObjectArrayElement(result, i, item);

        env->DeleteLocalRef(item);
        env->DeleteLocalRef(inputData);
    }

    env->ReleaseFloatArrayElements(prob_map, probMapPtr, JNI_ABORT);
    return result;
}

extern "C"
JNIEXPORT jobject JNICALL
Java_top_bogey_touch_1tool_bean_save_model_OcrModel_recPostProcess(JNIEnv *env, jclass clazz, jfloatArray output, jint num_classes, jint time_step) {
    vector<float> logits = jfloatarray_to_float_vector(env, output);
    float *logits_ptr = logits.data();

    vector<int> indices;

    float total_confidence = 0.0f;
    int char_count = 0;
    int prev_index = 0;

    for (int t = 0; t < time_step; ++t) {
        const float *step_logits = logits_ptr + t * num_classes;

        if (t + 1 < time_step) {
            __builtin_prefetch(logits_ptr + (t + 1) * num_classes, 0, 0);
        }

        int max_index = 0;
        float max_value = 0.0f;

#if USE_NEON
        ArgmaxNeon8(step_logits, num_classes, max_index, max_value);
#else
        max_value = step_logits[0];
        for (int c = 1; c < num_classes; ++c) {
            if (step_logits[c] > max_value) {
                max_value = step_logits[c];
                max_index = c;
            }
        }
#endif

        if (max_index == 0 || max_index == prev_index) {
            prev_index = max_index;
            continue;
        }
        prev_index = max_index;

        const int dict_idx = max_index - 1;
        if (dict_idx >= 0 && dict_idx < num_classes) {
            indices.push_back(dict_idx);
            total_confidence += max_value;
            ++char_count;
        }
    }

    float confidence = (char_count > 0) ? (total_confidence / char_count) : 0.0f;

    jclass outputCls = env->FindClass("top/bogey/touch_tool/bean/save/model/OcrRecOutput");
    jmethodID ctor = env->GetMethodID(outputCls, "<init>", "([IF)V");
    jintArray indicesArray = cpp_array_to_jintarray(env, indices.data(), indices.size());
    jobject result = env->NewObject(outputCls, ctor, indicesArray, confidence);
    env->DeleteLocalRef(indicesArray);
    return result;
}

#endif