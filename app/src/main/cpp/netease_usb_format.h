#pragma once
#include <cstddef>
#include <cstdint>
#include <vector>

namespace currentmusic_usb {
// Public libusb descriptor ABI and the pinned engine's public GetInfos result.
// These are returned values, never offsets into the engine's private objects.
struct InterfaceDescriptor {
    uint8_t length, type, number, alternate, endpoints, deviceClass, subclass, protocol, stringIndex;
    const void* endpoint;
    const uint8_t* extra;
    int extraLength;
};
struct Interface { const InterfaceDescriptor* alternate; int count; };
struct Config {
    uint8_t length, type;
    uint16_t totalLength;
    uint8_t interfaceCount, value, stringIndex, attributes, power;
    const Interface* interfaces;
    const uint8_t* extra;
    int extraLength;
};
struct StreamingInfo {
    uint8_t interfaceId = 0, alternate = 0;
    uint16_t reserved = 0;
    uint32_t currentRate = 0;
    uint8_t channels = 0, validBits = 0, subslotBytes = 0;
    uint8_t padding[5]{};
    std::vector<uint32_t> rates;
    uint32_t uacFormat = 0, reserved2 = 0;
    uint64_t currentBuffer = 0;
    bool available = false;
    uint8_t tail[7]{};
};
static_assert(sizeof(Config) == 40 && offsetof(Config, interfaces) == 16);
static_assert(sizeof(Interface) == 16 && sizeof(InterfaceDescriptor) == 40);
static_assert(sizeof(StreamingInfo) == 64 && offsetof(StreamingInfo, rates) == 16 &&
              offsetof(StreamingInfo, uacFormat) == 40);

// Validate UAC1 integer PCM candidates up to 384 kHz, including 2-, 3-, and 4-byte subslots.
// Reject silent precision truncation (e.g. 32-bit source -> 24 valid bits).
inline bool acceptsLossless(const StreamingInfo& info, int rate, int channels, int sourceBits) {
    if (rate < 8000 || rate > 384000 || channels < 1 || channels > 2 ||
        (sourceBits != 16 && sourceBits != 24 && sourceBits != 32)) return false;
    if (info.uacFormat != 1 || info.channels != channels ||
        (info.subslotBytes != 2 && info.subslotBytes != 3 && info.subslotBytes != 4) ||
        info.validBits < sourceBits || info.validBits > info.subslotBytes * 8) return false;
    for (auto allowed : info.rates) if (allowed == static_cast<uint32_t>(rate)) return true;
    return false;
}
inline int candidateScore(const StreamingInfo& info, int sourceBits) {
    // Higher score wins: exact match first, then 4-byte container (wider validBits preferred),
    // then 3-byte packed 24-bit container.
    if (sourceBits == 16) {
        if (info.subslotBytes == 2 && info.validBits == 16) return 400;
        if (info.subslotBytes == 4) return 300 + info.validBits;
        if (info.subslotBytes == 3) return 200 + info.validBits;
    } else if (sourceBits == 24) {
        if (info.subslotBytes == 4) return 300 + info.validBits;
        if (info.subslotBytes == 3 && info.validBits == 24) return 224;
    } else if (sourceBits == 32) {
        if (info.subslotBytes == 4 && info.validBits == 32) return 432;
    }
    return -1;
}
inline int selectBest(const std::vector<StreamingInfo>& infos, int rate, int channels, int sourceBits) {
    int selected = -1;
    int bestScore = -1;
    for (size_t i = 0; i < infos.size(); ++i) {
        if (!acceptsLossless(infos[i], rate, channels, sourceBits)) continue;
        const int score = candidateScore(infos[i], sourceBits);
        if (score > bestScore) {
            bestScore = score;
            selected = static_cast<int>(i);
        }
    }
    return selected;
}
// Legacy helper retained for callers/tests checking a fixed wire subslot width.
inline bool accepts(const StreamingInfo& info, int rate, int channels, int wireBytes, int sourceBits) {
    if (wireBytes != 2 && wireBytes != 3 && wireBytes != 4) return false;
    return info.subslotBytes == wireBytes && acceptsLossless(info, rate, channels, sourceBits);
}
inline int select(const std::vector<StreamingInfo>& infos, int rate, int channels, int wireBytes, int sourceBits) {
    int selected = -1;
    for (size_t i = 0; i < infos.size(); ++i) {
        if (accepts(infos[i], rate, channels, wireBytes, sourceBits) &&
            (selected < 0 || infos[i].validBits > infos[selected].validBits)) selected = static_cast<int>(i);
    }
    return selected;
}
}
