// SPDX-License-Identifier: GPL-3.0-only
// BeatNet by Mojtaba Heydari. See ThirdPartyNotices/BeatNet.md.
#pragma once

#include <cstdint>
#include <memory>
#include <vector>

namespace beatnet {
constexpr int frames = 1600;
constexpr int samples = 32 * 22050;
constexpr int bands = 136;
constexpr int features = 2 * bands;
constexpr int hidden = 150;
constexpr int gates = 4 * hidden;
constexpr int weights = 401125;
constexpr int planes = 8;

struct Model;

void extract(const float* mono, float* input, float* signals);
std::shared_ptr<const Model> unpack(const uint16_t* half);
void predict(const Model& model, const float* input, float* beat, float* downbeat);
void predict(const uint16_t* half, const float* input, float* beat, float* downbeat);
}
