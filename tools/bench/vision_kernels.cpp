// 由 vision_kernels.py 在真机直接运行，使用与 APK 相同的 NDK 和 ARM64 行内核。
#include "vision-neon.h"
#include <chrono>
#include <cstdio>
#include <cstring>
#include <random>
#include <vector>
#include <sys/mman.h>
#include <unistd.h>
#include <time.h>
#include <sys/resource.h>

using namespace vision;
using std::vector;

#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "failed line %d\n", __LINE__); std::abort(); } } while (0)

// 独立标量参考，禁用循环向量化，直接按通道求值。
__attribute__((noinline)) static RowStats scalar(const uint8_t *a, const uint8_t *b, int count, uint8_t t) {
    RowStats result;
#pragma clang loop vectorize(disable) interleave(disable)
    for (int i = 0; i < count; ++i) {
        if (b[4 * i + 3] <= 127) continue;
        result.pixels++;
        int maximum = 0;
#pragma clang loop unroll(disable) vectorize(disable)
        for (int c = 0; c < 3; ++c) {
            int x = a[i * 4 + c], y = b[i * 4 + c], delta = x - y;
            result.sum[c] += x;
            result.square[c] += x * x;
            result.dot[c] += x * y;
            result.sad[c] += std::abs(delta);
            result.ssd[c] += delta * delta;
            maximum = std::max(maximum, std::abs(delta));
        }
        result.candidates += maximum <= t;
    }
    return result;
}

// 无显式指令，按通道拆成编译器可向量化的归约循环。
static RowStats compilerStats(const uint8_t *a, const uint8_t *b, int n, uint8_t tol) {
    RowStats out;
    for (int c = 0; c < 3; c++) {
        uint64_t sum = 0, sq = 0, dot = 0, sad = 0, ssd = 0;
#pragma clang loop vectorize(enable)
        for (int i = 0; i < n; i++) {
            int mask = b[i*4+3] > 127;
            int x = a[i*4+c] * mask, y = b[i*4+c] * mask;
            sum += x;
            sq += x*x;
            dot += x*y;
            sad += std::abs(x-y);
            ssd += (x-y)*(x-y);
        }
        out.sum[c] = sum;
        out.square[c] = sq;
        out.dot[c] = dot;
        out.sad[c] = sad;
        out.ssd[c] = ssd;
    }
    uint64_t pixels = 0, candidates = 0;
#pragma clang loop vectorize(enable)
    for (int i = 0; i < n; i++) {
        int mask = b[i*4+3] > 127;
        pixels += mask;
        candidates += mask & (std::abs(a[i*4]-b[i*4]) <= tol) &
                (std::abs(a[i*4+1]-b[i*4+1]) <= tol) & (std::abs(a[i*4+2]-b[i*4+2]) <= tol);
    }
    out.pixels = pixels;
    out.candidates = candidates;
    return out;
}

struct Variant { const char *name; RowKernel run; };
static vector<Variant> variants{{"scalar", scalar}, {"compiler", compilerStats}, {"neon", neonStats}};

// 行尾紧贴不可读页，任何越界向量读写立即使整轮失败。
struct Guard {
    size_t page = size_t(sysconf(_SC_PAGESIZE));
    uint8_t *ptr;
    Guard() {
        ptr = static_cast<uint8_t *>(mmap(nullptr, 2 * page, PROT_READ | PROT_WRITE,
                                           MAP_PRIVATE | MAP_ANONYMOUS, -1, 0));
        CHECK(ptr != MAP_FAILED && mprotect(ptr + page, page, PROT_NONE) == 0);
    }
    ~Guard() { munmap(ptr, 2 * page); }
    uint8_t *tail(int size) { return ptr + page - size; }
};

static std::mt19937 randomBytes(20261216);

// 覆盖尾部、通道边界、容差、掩码和任意字节偏移，每组逐项比对。
static void verify() {
    Guard a, b, mask;
    for (int n = 0; n < 10000; n++) {
        int width = n < 256 ? n : int(randomBytes() % 511 + 1);
        int off = n < 256 ? 0 : n % 17;
        auto x = a.tail(4 * width + off), y = b.tail(4 * width + off / 2);
        auto out = mask.tail(width);
        uint8_t t = n % 4 == 0 ? 0 : n % 4 == 1 ? 255 : randomBytes();
        for (int i = 0; i < width * 4; i++) {
            x[i] = n % 11 == 0 ? 255 : randomBytes();
            y[i] = n % 11 == 0 ? 0 : randomBytes();
            if ((i & 3) == 3 && n % 5 == 0) y[i] = (i & 4) ? 127 : 128;
        }
        auto truth = scalar(x, y, width, t);
        for (auto &v : variants) CHECK(v.run(x, y, width, t) == truth);
        colorRow(x, out, width, 0, 128, 255, t);
        for (int i = 0; i < width; ++i)
            CHECK(out[i] == (x[4*i] <= t && std::abs(x[4*i+1] - 128) <= t && 255 - x[4*i+2] <= t ? 255 : 0));
    }
    // 超过 4K 画面，单行跨 4096 边界，累计平方差超过 32 位。
    constexpr int w = 8193, h = 4321;
    vector<uint8_t> x(w * 4 + 1, 255), y(w * 4 + 3, 0);
    for (int i = 0; i < w; ++i) y[i*4 + 6] = 255;
    auto expected = scalar(x.data()+1, y.data()+3, w, 0);
    for (auto &v : variants) {
        RowStats total;
        for (int r = 0; r < h; ++r) {
            auto row = v.run(x.data()+1, y.data()+3, w, 0);
            CHECK(row == expected);
            total.add(row);
        }
        for (auto value : total.ssd) CHECK(value == uint64_t(w) * h * 65025);
    }
}

static void measure(int width, int height, int iterations) {
    int step = width * 4 + 7;
    vector<uint8_t> x(step * height + 3), y((step + 6) * height + 5);
    for (auto &v : x) v = randomBytes();
    for (auto &v : y) v = randomBytes();
    RowStats expected;
    for (int r = 0; r < 3; ++r) {
        for (int i = -20; i < iterations; ++i) {
            for (size_t k = 0; k < variants.size(); k++) {
                auto v = variants[(i + 20 + k + r) % variants.size()];
                auto begin = std::chrono::steady_clock::now();
                RowStats result;
                for (int j = 0; j < height; ++j)
                    result.add(v.run(x.data()+3+j*step, y.data()+5+j*(step+6), width, 19));
                auto ns = std::chrono::duration_cast<std::chrono::nanoseconds>(
                        std::chrono::steady_clock::now() - begin).count();
                if (r == 0 && i == -20 && k == 0) expected = result;
                CHECK(result == expected);
                if (i >= 0) std::printf("%dx%d,%s,%d,%lld\n", width, height, v.name, r, (long long)ns);
            }
        }
    }
}

int main() {
    if (hasDotProduct()) variants.push_back({"dot", dotStats});
    CHECK(selectStats() == variants.back().run);
    verify();
    std::puts("scene,mode,round,ns");
    measure(127, 17, 1000);
    measure(641, 359, 100);
    rusage usage{};
    getrusage(RUSAGE_SELF, &usage);
    std::printf("end,%d,%ld,%lld\n", int(hasDotProduct()), usage.ru_maxrss, (long long)clock()*1000/CLOCKS_PER_SEC);
}
