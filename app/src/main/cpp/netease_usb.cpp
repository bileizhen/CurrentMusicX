// CurrentMusic adapter for the unmodified, SHA-256-pinned NetEase 9.6.15 arm64
// USB engine. Recovered ABI and restrictions: NETEASE_USB_OUTPUT.md.
// No player/JNI registration, account APIs, or binary patches are used.
#include <jni.h>
#include <dlfcn.h>
#include <unistd.h>
#include <fcntl.h>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <thread>
#include "netease_usb_format.h"
#include "netease_usb_status.h"
#include "netease_usb_write.h"
#include <android/log.h>

namespace {
struct AudioFormat {
    uint8_t channels, bits;
    uint16_t reserved = 0;
    uint32_t rate, sampleFormat;
};
static_assert(sizeof(AudioFormat) == 12 && offsetof(AudioFormat, rate) == 4);
template<class T> T symbol(void* library, const char* name) {
    auto value = reinterpret_cast<T>(dlsym(library, name));
    if (!value) throw std::runtime_error("[USB_DRIVER_ABI] missing native interface");
    return value;
}
struct Api {
    void* library = dlopen("libncmusbaudio.so", RTLD_NOW | RTLD_LOCAL);
    void* (*manager)();
    void (*use)(void*, int);
    std::shared_ptr<void> (*create)(void*, int);
    void (*discard)(void*);
    bool (*supports)(void*, AudioFormat, int&);
    int (*select)(void*, int, AudioFormat);
    void (*floatInput)(void*, bool);
    int (*start)(void*);
    int (*pause)(void*);
    int (*resume)(void*);
    bool (*push)(void*, uint8_t*, unsigned);
    int (*leftMs)(void*);
    int (*aheadMs)(void*);
    int (*status)(void*);
    bool (*lost)(void*);
    void* (*usbDevice)(void*);
    int (*getConfig)(void*, const currentmusic_usb::Config**);
    void (*freeConfig)(const currentmusic_usb::Config*);
    void* (*getInterface)(void*, uint8_t);
    bool (*isOutput)(void*);
    std::vector<currentmusic_usb::StreamingInfo> (*infos)(void*);
    bool (*suggest)(void*, AudioFormat, AudioFormat&, int&, bool);
    bool (*isSupportVolume)(void*);
    bool (*setCurrentVolume)(void*, float);
    bool (*setMute)(void*, bool);
    void (*startFadeIn)(void*, unsigned);
    Api() {
        if (!library) throw std::runtime_error("[USB_DRIVER_LOAD] NetEase USB engine unavailable");
        try {
#define LOAD(field, name) field = symbol<decltype(field)>(library, name)
        LOAD(manager, "_ZN3Usb13DeviceManager9sharedMgrEv");
        LOAD(use, "_ZN3Usb13DeviceManager9UseDeviceEi");
        LOAD(create, "_ZN3Usb13DeviceManager12CreateDeviceEi");
        LOAD(discard, "_ZN3Usb13DeviceManager13DiscardDeviceEv");
        LOAD(supports, "_ZN3Usb15AudioDeviceImpl20IsSupportAudioFormatENS_11AudioFormatERi");
        LOAD(select, "_ZN3Usb15AudioDeviceImpl17SelectAudioFormatEiNS_11AudioFormatE");
        LOAD(floatInput, "_ZN3Usb15AudioDeviceImpl11EnableFloatEb");
        LOAD(start, "_ZN3Usb15AudioDeviceImpl5StartEv");
        LOAD(pause, "_ZN3Usb15AudioDeviceImpl5PauseEv");
        LOAD(resume, "_ZN3Usb15AudioDeviceImpl6ResumeEv");
        LOAD(push, "_ZN3Usb15AudioDeviceImpl4PushEPhj");
        LOAD(leftMs, "_ZN3Usb15AudioDeviceImpl15GetLeftDataTimeEv");
        LOAD(aheadMs, "_ZN3Usb15AudioDeviceImpl16getDeviceAheadMsEv");
        LOAD(status, "_ZN3Usb15AudioDeviceImpl13GetXferStatusEv");
        LOAD(lost, "_ZN3Usb15AudioDeviceImpl12IsDeviceLostEv");
        LOAD(usbDevice, "_ZN3Usb15AudioDeviceImpl9getDeviceEv");
        LOAD(getConfig, "libusb_get_active_config_descriptor");
        LOAD(freeConfig, "libusb_free_config_descriptor");
        LOAD(getInterface, "_ZN3Usb15AudioDeviceImpl21getStreamingInterfaceEh");
        LOAD(isOutput, "_ZN3Usb23AudioStreamingInterface8IsOutputEv");
        LOAD(infos, "_ZN3Usb23AudioStreamingInterface8GetInfosEv");
        LOAD(suggest, "_ZN3Usb15AudioDeviceImpl21GetSuggestAudioFormatENS_11AudioFormatERS1_Rib");
        LOAD(isSupportVolume, "_ZN3Usb15AudioDeviceImpl22IsSupportVolumeControlEv");
        LOAD(setCurrentVolume, "_ZN3Usb15AudioDeviceImpl16SetCurrentVolumeEf");
        LOAD(setMute, "_ZN3Usb15AudioDeviceImpl7SetMuteEb");
        LOAD(startFadeIn, "_ZN3Usb15AudioDeviceImpl11startFadeInEj");
#undef LOAD
        } catch (...) { dlclose(library); throw; }
    }
};
Api& api() { static Api value; return value; }
struct Stream {
    void* manager = nullptr;
    std::shared_ptr<void> device;
    int fd = -1, rate = 0, frameBytes = 0;
    bool hwVolume = false;
    float lastVolume = -1.0f;
    int wireBytes = 0;
    int validBits = 0;
    int64_t bytes = 0, position = 0;
    std::chrono::steady_clock::time_point emptySince{};
    bool playing = false;
    int lastTransferStatus = -999;
    currentmusic_usb::WriteRetryWindow writeRetry;
    ~Stream() {
        // Destroy engine-owned device references before exiting libusb. The engine
        // stops its streaming/event threads and releases claimed USB interfaces.
        device.reset();
        if (manager) api().discard(manager);
        if (fd >= 0) ::close(fd);
    }
};
std::mutex mutex;
std::unique_ptr<Stream> active;
int64_t generation = 0;
std::string diagnostics;
void record(const std::string& line) {
    if (diagnostics.size() < 48000) diagnostics += line + "\n";
    __android_log_write(ANDROID_LOG_INFO, "CurrentMusicAudio", line.c_str());
}
std::vector<currentmusic_usb::StreamingInfo> candidates(void* device) {
    auto& a = api();
    const currentmusic_usb::Config* raw = nullptr;
    const auto usb = a.usbDevice(device);
    if (!usb || a.getConfig(usb, &raw) != 0 || !raw)
        throw std::runtime_error("[USB_CAPABILITIES] cannot read active USB configuration");
    std::unique_ptr<const currentmusic_usb::Config, decltype(a.freeConfig)> config(raw, a.freeConfig);
    if (config->length < 9 || config->type != 2 || config->totalLength < config->length ||
        (!config->interfaces && config->interfaceCount)) throw std::runtime_error("[USB_CAPABILITIES] invalid USB configuration");
    std::vector<currentmusic_usb::StreamingInfo> result;
    // Same order as AudioDeviceImpl::initAudioStreamingInterfaces and
    // setupOutputAudioStreamingInfo. Sorting interface IDs would corrupt indices.
    for (int i = 0; i < config->interfaceCount; ++i) {
        const auto& group = config->interfaces[i];
        if (group.count < 0 || group.count > 256 || (group.count > 0 && !group.alternate))
            throw std::runtime_error("[USB_CAPABILITIES] invalid alternate-setting list");
        if (group.count == 0) continue;
        const auto& first = group.alternate[0];
        if (first.length < 9 || first.type != 4)
            throw std::runtime_error("[USB_CAPABILITIES] invalid audio interface descriptor");
        if (first.deviceClass != 1 || first.subclass != 2) continue;
        auto face = a.getInterface(device, first.number);
        if (!face || !a.isOutput(face)) continue;
        auto entries = a.infos(face);
        if (entries.size() > 512 || result.size() + entries.size() > 512 ||
            std::any_of(entries.begin(), entries.end(), [](const auto& info) { return info.rates.size() > 512; }))
            throw std::runtime_error("[USB_CAPABILITIES] excessive native format declarations");
        result.insert(result.end(), entries.begin(), entries.end());
    }
    record("usbHost.supported.count=" + std::to_string(result.size()));
    for (size_t i = 0; i < result.size(); ++i) {
        const auto& info = result[i];
        auto out = "usbHost.supported[" + std::to_string(i) + "]=interface=" + std::to_string(info.interfaceId) +
            " alt=" + std::to_string(info.alternate) + " channels=" + std::to_string(info.channels) +
            " validBits=" + std::to_string(info.validBits) + " subslotBytes=" + std::to_string(info.subslotBytes) +
            " uacFormat=" + std::to_string(info.uacFormat) + " rates=[";
        for (size_t n = 0; n < info.rates.size() && n < 64; ++n) { if (n) out += ','; out += std::to_string(info.rates[n]); }
        if (info.rates.size() > 64) out += ",...(" + std::to_string(info.rates.size()) + " total)";
        out += ']'; record(out);
    }
    return result;
}
void fail(JNIEnv* env, const std::exception& error) {
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), error.what());
}
Stream& stream(jlong id, const char* stage = "verify") {
    if (!active || id != generation) throw std::runtime_error("[USB_CLOSED] output already released");
    auto& s = *active;
    const bool detached = api().lost(s.device.get());
    const int status = api().status(s.device.get());
    if (status != s.lastTransferStatus || detached) {
        record("usbHost.transfer stage=" + std::string(stage) + " raw=" + std::to_string(status) +
            " state=" + currentmusic_usb::transferLabel(status) + " detached=" + std::to_string(detached));
        s.lastTransferStatus = status;
    }
    if (currentmusic_usb::transferHealthy(status, detached)) return s;
    if (detached) throw std::runtime_error("[USB_DISCONNECTED] native driver reports DAC detached; transferStatus=" + std::to_string(status));
    switch (currentmusic_usb::transferState(status)) {
        case currentmusic_usb::TransferState::Idle:
        case currentmusic_usb::TransferState::Running: break;
        case currentmusic_usb::TransferState::Timeout:
            throw std::runtime_error("[USB_TIMEOUT] all native transfers timed out; transferStatus=2");
        case currentmusic_usb::TransferState::Error:
            throw std::runtime_error("[USB_TRANSFER_ERROR] native transfers failed; transferStatus=3");
        default: throw std::runtime_error("[USB_STATUS_UNKNOWN] unrecognized native transfer status=" + std::to_string(status));
    }
    return *active;
}
int64_t position(Stream& s) {
    // Engine queue/in-flight estimates, not a DAC hardware timestamp.
    auto duration = s.bytes / s.frameBytes * 1000000 / s.rate;
    auto queued = std::max(0, api().leftMs(s.device.get())) + std::max(0, api().aheadMs(s.device.get()));
    auto next = std::max<int64_t>(0, duration - int64_t(queued) * 1000);
    // Both engine counters truncate to milliseconds. A zero estimate must settle
    // before exposing the final byte as drained, otherwise Media3 could close the
    // device with the final fractional-millisecond USB packet still in flight.
    if (duration > 0 && queued == 0) {
        auto now = std::chrono::steady_clock::now();
        if (s.emptySince == std::chrono::steady_clock::time_point{}) s.emptySince = now;
        if (now - s.emptySince < std::chrono::milliseconds(20)) next = duration - 1;
    } else s.emptySince = {};
    s.position = std::max(s.position, next);
    return s.position;
}
}

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_currencortex_music_core_media_NeteaseUsbBridge_checkAbi(JNIEnv* env, jobject) {
    try { api(); return true; } catch (const std::exception& error) { fail(env, error); return false; }
}
#ifndef NDEBUG
// Exercises the production selection predicate with native fixtures, no USB I/O.
extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_currencortex_music_core_media_NeteaseUsbBridge_testFormatSelection(JNIEnv*, jobject) {
    using namespace currentmusic_usb;
    StreamingInfo i24_4;
    i24_4.channels = 2; i24_4.validBits = 24; i24_4.subslotBytes = 4; i24_4.uacFormat = 1; i24_4.rates = {44100, 48000, 192000, 384000};
    if (!accepts(i24_4, 192000, 2, 4, 24) || accepts(i24_4, 192000, 2, 4, 32)) return false;
    if (accepts(i24_4, 96000, 2, 4, 24) || accepts(i24_4, 192000, 1, 4, 24)) return false;
    if (!acceptsLossless(i24_4, 384000, 2, 24) || !acceptsLossless(i24_4, 384000, 2, 16)) return false;

    StreamingInfo i24_3 = i24_4;
    i24_3.subslotBytes = 3;
    if (!acceptsLossless(i24_3, 192000, 2, 24) || acceptsLossless(i24_3, 192000, 2, 32)) return false;
    if (selectBest({i24_3, i24_4}, 192000, 2, 24) != 1) return false;
    if (selectBest({i24_3}, 192000, 2, 24) != 0) return false;

    StreamingInfo i16_2 = i24_4;
    i16_2.validBits = 16; i16_2.subslotBytes = 2;
    if (selectBest({i24_4, i16_2}, 192000, 2, 16) != 1) return false;
    if (selectBest({i24_4}, 192000, 2, 16) != 0) return false;

    auto wider32 = i24_4; wider32.validBits = 32;
    if (select({i24_4, wider32}, 192000, 2, 4, 24) != 1 || select({i24_4}, 192000, 2, 4, 32) != -1) return false;
    if (selectBest({i24_4, wider32}, 384000, 2, 32) != 1 || selectBest({i24_4}, 384000, 2, 32) != -1) return false;
    auto lower = i24_4; lower.rates = {48000};
    if (select({lower, i24_4}, 192000, 2, 4, 24) != 1) return false;
    return true;
}
extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_currencortex_music_core_media_NeteaseUsbBridge_testTransferState(JNIEnv*, jobject, jint raw, jboolean detached) {
    return currentmusic_usb::transferHealthy(raw, detached == JNI_TRUE);
}
extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_currencortex_music_core_media_NeteaseUsbBridge_testWritePolicy(JNIEnv*, jobject) {
    using currentmusic_usb::WriteRetryWindow;
    using Clock = std::chrono::steady_clock;
    if (currentmusic_usb::queueTargetMs(96000) != 100 || currentmusic_usb::queueTargetMs(176400) != 250 ||
        currentmusic_usb::queueTargetMs(192000) != 250) return false;
    WriteRetryWindow retry;
    const auto start = Clock::time_point{};
    if (retry.expired(start) || retry.noteRejection(start) != 1 || retry.expired(start + std::chrono::milliseconds(499)) ||
        !retry.expired(start + std::chrono::milliseconds(500))) return false;
    retry.noteAccepted();
    return retry.rejections == 0 && !retry.expired(start + std::chrono::seconds(1));
}
#endif
extern "C" JNIEXPORT jlong JNICALL
Java_io_github_currencortex_music_core_media_NeteaseUsbBridge_open(JNIEnv* env, jobject, jint fd, jint rate, jint channels,
    jint sourceBits, jfloat initialVolume, jboolean disableFadeIn, jintArray outNegotiated) {
    std::lock_guard<std::mutex> lock(mutex);
    try {
        diagnostics.clear();
        record("usbHost.adapter=ncm-usb-v5-hwvol-nofade-3byte-384k");
        if (active) throw std::runtime_error("[USB_BUSY] another exclusive stream owns the DAC");
        if (fd < 0 || rate < 8000 || rate > 384000 || channels < 1 || channels > 2 ||
            (sourceBits != 16 && sourceBits != 24 && sourceBits != 32) ||
            !outNegotiated || env->GetArrayLength(outNegotiated) < 4)
            throw std::runtime_error("[USB_PCM] this pinned adapter accepts only 16/24/32-bit integer PCM, mono/stereo, 8-384 kHz");
        auto next = std::make_unique<Stream>();
        next->fd = fcntl(fd, F_DUPFD_CLOEXEC, 0);
        if (next->fd < 0) throw std::runtime_error("[USB_FD] could not retain authorized USB descriptor");
        auto& a = api();
        next->manager = a.manager();
        if (!next->manager) throw std::runtime_error("[USB_DRIVER_INIT] could not initialize USB manager");
        a.use(next->manager, next->fd);
        next->device = a.create(next->manager, next->fd);
        if (!next->device) throw std::runtime_error("[USB_OPEN] engine could not open the authorized USB device");
        const auto all = candidates(next->device.get());
        const int index = currentmusic_usb::selectBest(all, rate, channels, sourceBits);
        if (index < 0) {
            AudioFormat probeFormat{uint8_t(channels), uint8_t(sourceBits <= 16 ? 16 : 32), 0, uint32_t(rate), uint32_t(sourceBits <= 16 ? 1 : 2)};
            AudioFormat suggested{}; int suggestedIndex = -1;
            if (a.suggest(next->device.get(), probeFormat, suggested, suggestedIndex, false)) {
                record("usbHost.suggestion=index=" + std::to_string(suggestedIndex) + " rate=" + std::to_string(suggested.rate) +
                    " channels=" + std::to_string(suggested.channels) + " bits=" + std::to_string(suggested.bits) + " applied=false");
            }
            throw std::runtime_error("[USB_FORMAT] USB candidates do not preserve requested rate, channels, and sample precision; see supported configurations in diagnostics");
        }
        const auto& chosen = all[index];
        const int wireBytes = chosen.subslotBytes;
        const int wireBits = wireBytes * 8;
        const uint32_t sampleFormat = wireBytes == 2 ? 1u : wireBytes == 4 ? 2u : 0xFFu;
        AudioFormat format{uint8_t(channels), uint8_t(wireBits), 0, uint32_t(rate), sampleFormat};
        int shortcutIndex = -1;
        const bool shortcut = a.supports(next->device.get(), format, shortcutIndex);
        record("usbHost.shortcut.accepted=" + std::to_string(shortcut) + " index=" + std::to_string(shortcutIndex));
        record("usbHost.selected=index=" + std::to_string(index) + " rate=" + std::to_string(rate) +
            " sourceBits=" + std::to_string(sourceBits) + " validBits=" + std::to_string(chosen.validBits) +
            " containerBytes=" + std::to_string(wireBytes) + " shortcutBypassed=" + std::to_string(!shortcut));
        if (a.select(next->device.get(), index, format) != 0)
            throw std::runtime_error("[USB_NEGOTIATION] USB interface claim or sample-rate negotiation failed");
        a.floatInput(next->device.get(), false);
        const bool volSupported = a.isSupportVolume(next->device.get());
        const float targetVol = volSupported
            ? (std::isfinite(initialVolume) ? std::clamp(float(initialVolume), 0.0f, 1.0f) : 1.0f)
            : 1.0f;
        // SetCurrentVolume before Start prevents Start() from defaulting volume to 0.5f.
        // When hardware volume is absent or fails to apply, keep 1.0f in the native engine
        // (for non-hwVolume fallback) and only expose hwVol=true when both supported & applied.
        const bool volApplied = a.setCurrentVolume(next->device.get(), targetVol);
        const bool hwVol = volSupported && volApplied;
        record("usbHost.hardwareVolume supported=" + std::to_string(volSupported) +
            " applied=" + std::to_string(volApplied) + " active=" + std::to_string(hwVol) +
            " initial=" + std::to_string(targetVol));
        // Start clears the ring. Do it before accepting any PCM, then pause. Later
        // play uses Resume, so audio queued while paused is preserved.
        const int started = a.start(next->device.get());
        record("usbHost.initialize stage=start return=" + std::to_string(started));
        if (started != 0) throw std::runtime_error("[USB_START] native Start failed; result=" + std::to_string(started));
        const int paused = a.pause(next->device.get());
        record("usbHost.initialize stage=pause-after-start return=" + std::to_string(paused));
        if (paused != 0) throw std::runtime_error("[USB_INIT_PAUSE] native initial Pause failed; result=" + std::to_string(paused));
        if (disableFadeIn == JNI_TRUE) {
            a.startFadeIn(next->device.get(), 0);
            record("usbHost.fadeIn=disabled");
        }
        next->rate = rate;
        next->frameBytes = channels * wireBytes;
        next->hwVolume = hwVol;
        next->lastVolume = targetVol;
        next->wireBytes = wireBytes;
        next->validBits = chosen.validBits;
        const jint negotiated[4] = { wireBytes, int(chosen.validBits), hwVol ? 1 : 0, index };
        env->SetIntArrayRegion(outNegotiated, 0, 4, negotiated);
        record("usbHost.buffer policy=auto-high-rate targetMs=" + std::to_string(currentmusic_usb::queueTargetMs(rate)) +
            " nativeRingMinBytes=524288 maxPushBytes=8192 retryAttempts=3 retryWindowMs=500");
        active = std::move(next);
        const auto id = ++generation;
        try { stream(id, "start-paused"); } catch (...) { active.reset(); throw; }
        return id;
    } catch (const std::exception& error) { fail(env, error); return 0; }
}
extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_currencortex_music_core_media_NeteaseUsbBridge_setVolume(JNIEnv* env, jobject, jlong id, jfloat volume) {
    std::lock_guard<std::mutex> lock(mutex);
    try {
        auto& s = stream(id, "volume");
        if (!s.hwVolume) return JNI_FALSE;
        const float clamped = std::isfinite(volume) ? std::clamp(float(volume), 0.0f, 1.0f) : 0.0f;
        if (std::abs(clamped - s.lastVolume) < 0.002f) return JNI_TRUE;
        const bool ok = api().setCurrentVolume(s.device.get(), clamped);
        if (ok) {
            s.lastVolume = clamped;
            record("usbHost.hardwareVolume.set=" + std::to_string(clamped));
        } else {
            s.hwVolume = false;
            record("usbHost.hardwareVolume.failed target=" + std::to_string(clamped) + " fallback=software");
        }
        return ok ? JNI_TRUE : JNI_FALSE;
    } catch (const std::exception& error) { fail(env, error); return JNI_FALSE; }
}
extern "C" JNIEXPORT jstring JNICALL
Java_io_github_currencortex_music_core_media_NeteaseUsbBridge_diagnostics(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(mutex);
    auto result = env->NewStringUTF(diagnostics.c_str());
    if (result) diagnostics.clear();
    return result;
}
extern "C" JNIEXPORT jint JNICALL
Java_io_github_currencortex_music_core_media_NeteaseUsbBridge_write(JNIEnv* env, jobject, jlong id, jobject buffer, jint offset, jint count) {
    std::lock_guard<std::mutex> lock(mutex);
    try {
        auto& s = stream(id, "write");
        auto data = static_cast<uint8_t*>(env->GetDirectBufferAddress(buffer));
        auto capacity = env->GetDirectBufferCapacity(buffer);
        if (!data || offset < 0 || count < 0 || int64_t(offset) + count > capacity || count % s.frameBytes != 0)
            throw std::runtime_error("[USB_BUFFER] invalid PCM buffer bounds or frame alignment");
        // Pinned SelectAudioFormat guarantees >=512 KiB. At the admitted maximum
        // 192 kHz/stereo/32 bit, 250 ms + one 8192-byte write + rounding is <384 KiB.
        // One serialized producer and no other callers can overrun this ring. Push
        // reports bool rather than consumed bytes, so never feed an unbounded block.
        const int leftMs = std::max(0, api().leftMs(s.device.get()));
        if (leftMs >= currentmusic_usb::queueTargetMs(s.rate)) return 0;
        auto accepted = std::min(count, 8192 / s.frameBytes * s.frameBytes);
        if (accepted == 0) return 0;
        bool pushed = false;
        for (int attempt = 1; attempt <= 3 && !pushed; ++attempt) {
            pushed = api().push(s.device.get(), data + offset, accepted);
            if (pushed) break;
            const auto now = std::chrono::steady_clock::now();
            const int rejections = s.writeRetry.noteRejection(now);
            if (rejections <= 3 || rejections % 32 == 0)
                record("usbHost.writeRetry rejected attempt=" + std::to_string(rejections) +
                    " elapsedMs=" + std::to_string(s.writeRetry.elapsedMs(now)) + " bytes=" + std::to_string(accepted) +
                    " status=" + std::to_string(s.lastTransferStatus) + " leftMs=" + std::to_string(leftMs) +
                    " aheadMs=" + std::to_string(std::max(0, api().aheadMs(s.device.get()))) +
                    " playing=" + std::to_string(s.playing));
            if (attempt < 3) std::this_thread::sleep_for(std::chrono::milliseconds(1));
        }
        const auto now = std::chrono::steady_clock::now();
        if (!pushed) {
            if (s.writeRetry.expired(now)) {
                record("usbHost.writeRetry exhausted elapsedMs=" + std::to_string(s.writeRetry.elapsedMs(now)) +
                    " rejected=" + std::to_string(s.writeRetry.rejections));
                throw std::runtime_error("[USB_WRITE] native USB ring rejected PCM for " +
                    std::to_string(s.writeRetry.elapsedMs(now)) + " ms; status=" + std::to_string(s.lastTransferStatus) +
                    " leftMs=" + std::to_string(leftMs) + " playing=" + std::to_string(s.playing));
            }
            return 0;
        }
        if (s.writeRetry.rejections > 0)
            record("usbHost.writeRetry recovered rejected=" + std::to_string(s.writeRetry.rejections) +
                " elapsedMs=" + std::to_string(s.writeRetry.elapsedMs(now)) + " accepted=" + std::to_string(accepted));
        s.writeRetry.noteAccepted();
        s.bytes += accepted;
        s.emptySince = {};
        return accepted;
    } catch (const std::exception& error) { fail(env, error); return -1; }
}
extern "C" JNIEXPORT void JNICALL
Java_io_github_currencortex_music_core_media_NeteaseUsbBridge_play(JNIEnv* env, jobject, jlong id, jboolean playing) {
    std::lock_guard<std::mutex> lock(mutex);
    try {
        auto& s = stream(id, playing ? "resume" : "pause");
        if (s.playing == bool(playing)) return;
        if ((playing ? api().resume(s.device.get()) : api().pause(s.device.get())) != 0)
            throw std::runtime_error("[USB_STATE] native pause/resume failed");
        s.playing = playing;
    } catch (const std::exception& error) { fail(env, error); }
}
extern "C" JNIEXPORT jlong JNICALL
Java_io_github_currencortex_music_core_media_NeteaseUsbBridge_position(JNIEnv* env, jobject, jlong id) {
    std::lock_guard<std::mutex> lock(mutex);
    try { return position(stream(id)); } catch (const std::exception& error) { fail(env, error); return 0; }
}
extern "C" JNIEXPORT void JNICALL
Java_io_github_currencortex_music_core_media_NeteaseUsbBridge_verify(JNIEnv* env, jobject, jlong id) {
    std::lock_guard<std::mutex> lock(mutex);
    try { stream(id); } catch (const std::exception& error) { fail(env, error); }
}
extern "C" JNIEXPORT void JNICALL
Java_io_github_currencortex_music_core_media_NeteaseUsbBridge_close(JNIEnv*, jobject, jlong id) {
    std::lock_guard<std::mutex> lock(mutex);
    if (active && id == generation) active.reset();
}
