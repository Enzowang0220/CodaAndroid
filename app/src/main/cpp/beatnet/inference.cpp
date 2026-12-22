// SPDX-License-Identifier: GPL-3.0-only
// BeatNet generic CRNN, Mojtaba Heydari. Architecture and gate mapping from
// MeloX Tools/BeatNet/convert_beatnet.py and Coda v0.1.6 BeatNetBDA/model.mil.
#include "beatnet.h"
#include <algorithm>
#include <cmath>

namespace beatnet {
namespace {
// All Android ABIs, including ARMv7 without FP16 instructions. The packaged
// weights are finite. Expand once per window and accumulate in FP32.
float expand(uint16_t bits) {
    const int exponent = (bits >> 10) & 31;
    const int fraction = bits & 1023;
    const float value = std::ldexp(float(fraction + (exponent ? 1024 : 0)), std::max(1, exponent) - 25);
    return bits & 0x8000 ? -value : value;
}

// Transpose on unpack. Contiguous, independent output elements allow SIMD
// without changing the reduction order or requiring a CPU-specific library.
template<int rows, int columns>
struct Matrix {
    std::vector<float> w;
    explicit Matrix(const uint16_t*& src) : w(rows * columns) {
        for (int i = 0; i < rows; ++i)
            for (int j = 0; j < columns; ++j) w[j * rows + i] = expand(*src++);
    }

    void add(const float* x, float* __restrict y) const {
        for (int j = 0; j < columns; ++j) {
            const float* column = w.data() + j * rows;
            const float value = x[j];
            for (int i = 0; i < rows; ++i) y[i] += column[i] * value;
        }
    }
};

template<int size>
struct Vector {
    float v[size];
    explicit Vector(const uint16_t*& src) {
        for (auto& x : v) x = expand(*src++);
    }
};

float sigmoid(float x) { return 1.f / (1.f + std::exp(-x)); }

struct LstmWeights {
    Matrix<gates, hidden> input, recurrent;
    Vector<gates> bias;

    explicit LstmWeights(const uint16_t*& src) : input(src), recurrent(src), bias(src) {}
};

struct LstmState {
    float state[hidden] = {}, cell[hidden] = {};

    void step(const LstmWeights& weights, const float* x) {
        float z[gates];
        std::copy_n(weights.bias.v, gates, z);
        weights.input.add(x, z);
        weights.recurrent.add(state, z);
        // Core ML uses I,F,O,G and a single fused bias. No state crosses a window.
        for (int i = 0; i < hidden; ++i) {
            cell[i] = sigmoid(z[i + hidden]) * cell[i] +
                      sigmoid(z[i]) * std::tanh(z[i + 3 * hidden]);
            state[i] = sigmoid(z[i + 2 * hidden]) * std::tanh(cell[i]);
        }
    }
};
} // namespace

struct Model {
    Vector<20> kernels;
    Vector<2> biases;
    Matrix<hidden, 262> projection;
    Vector<hidden> offset;
    LstmWeights first, second;
    Matrix<3, hidden> classifier;
    Vector<3> bias;

    explicit Model(const uint16_t* src)
        : kernels(src),
          biases(src),
          projection(src),
          offset(src),
          first(src),
          second(src),
          classifier(src),
          bias(src) {}
};

std::shared_ptr<const Model> unpack(const uint16_t* half) {
    return std::make_shared<Model>(half);
}

void predict(const Model& model, const float* input, float* beat, float* downbeat) {
    LstmState first, second;
    for (int t = 0; t < frames; ++t, input += features) {
        float pooled[262];
        // Conv1d(1,2,10) -> ReLU -> MaxPool1d(2). The last unpaired bin is discarded.
        for (int c = 0; c < 2; ++c) {
            for (int j = 0; j < 131; ++j) {
                float a = model.biases.v[c], b = a;
                for (int k = 0; k < 10; ++k) {
                    const float w = model.kernels.v[c * 10 + k];
                    a += input[2 * j + k] * w;
                    b += input[2 * j + k + 1] * w;
                }
                pooled[c * 131 + j] = std::max({a, b, 0.f});
            }
        }
        float projected[hidden], logits[3];
        std::copy_n(model.offset.v, hidden, projected);
        model.projection.add(pooled, projected);
        first.step(model.first, projected);
        second.step(model.second, first.state);
        std::copy_n(model.bias.v, 3, logits);
        model.classifier.add(second.state, logits);
        const float peak = std::max({logits[0], logits[1], logits[2]});
        for (auto& value : logits) value = std::exp(value - peak);
        const float total = logits[0] + logits[1] + logits[2];
        beat[t] = logits[0] / total;
        downbeat[t] = logits[1] / total;
    }
}

void predict(const uint16_t* half, const float* input, float* beat, float* downbeat) {
    const Model model(half);
    predict(model, input, beat, downbeat);
}
} // namespace beatnet
