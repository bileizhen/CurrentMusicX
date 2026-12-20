// Shared mode, interleaved 48 kHz signed 16-bit stereo from the FFmpeg worker.
// All methods including release are called on the same playback worker.
#include <mmdeviceapi.h>
#include <audioclient.h>
typedef struct {
    IAudioClient *client;
    IAudioRenderClient *render;
    UINT32 capacity;
} OutputSession;

__declspec(dllexport) void output_close(OutputSession *s) {
    if (!s) return;
    if (s->client) IAudioClient_Stop(s->client);
    if (s->render) IAudioRenderClient_Release(s->render);
    if (s->client) IAudioClient_Release(s->client);
    free(s);
    CoUninitialize();
}
__declspec(dllexport) OutputSession *output_open(void) {
    static const GUID cls = {0xbcde0395,0xe52f,0x467c,{0x8e,0x3d,0xc4,0x57,0x92,0x91,0x69,0x2e}};
    static const GUID enumerator = {0xa95664d2,0x9614,0x4f35,{0xa7,0x46,0xde,0x8d,0xb6,0x36,0x17,0xe6}};
    static const GUID client = {0x1cb9ad4c,0xdbfa,0x4c32,{0xb1,0x78,0xc2,0xf5,0x68,0xa7,0x03,0xb2}};
    static const GUID render = {0xf294acfc,0x3146,0x4483,{0xa7,0xbf,0xad,0xdc,0xa7,0xc2,0x60,0xe2}};
    IMMDeviceEnumerator *devices = NULL;
    IMMDevice *device = NULL;
    WAVEFORMATEX format = {WAVE_FORMAT_PCM,2,48000,192000,4,16,0};
    HRESULT hr = CoInitializeEx(NULL,COINIT_MULTITHREADED);
    if (FAILED(hr)) return NULL;
    OutputSession *s = calloc(1,sizeof(*s));
    if (!s) { CoUninitialize(); return NULL; }
    TRY(CoCreateInstance(&cls,NULL,CLSCTX_ALL,&enumerator,(void**)&devices));
    TRY(IMMDeviceEnumerator_GetDefaultAudioEndpoint(devices,eRender,eMultimedia,&device));
    TRY(IMMDevice_Activate(device,&client,CLSCTX_ALL,NULL,(void**)&s->client));
    TRY(IAudioClient_Initialize(s->client,AUDCLNT_SHAREMODE_SHARED,
        AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM|AUDCLNT_STREAMFLAGS_SRC_DEFAULT_QUALITY,
        600000,0,&format,NULL));
    TRY(IAudioClient_GetBufferSize(s->client,&s->capacity));
    TRY(IAudioClient_GetService(s->client,&render,(void**)&s->render));
done:
    if (device) IMMDevice_Release(device);
    if (devices) IMMDeviceEnumerator_Release(devices);
    if (FAILED(hr) || !s->capacity) { output_close(s); return NULL; }
    return s;
}
__declspec(dllexport) int output_capacity(OutputSession *s) { return (int)s->capacity; }
__declspec(dllexport) int output_padding(OutputSession *s) {
    UINT32 frames;
    if (FAILED(IAudioClient_GetCurrentPadding(s->client,&frames))) return -1;
    return (int)frames;
}
__declspec(dllexport) HRESULT output_running(OutputSession *s,int run) {
    return run ? IAudioClient_Start(s->client) : IAudioClient_Stop(s->client);
}
__declspec(dllexport) HRESULT output_write(OutputSession *s,const BYTE *bytes,int frames) {
    BYTE *out = NULL;
    if (!bytes || frames <= 0 || (UINT32)frames > s->capacity) return E_INVALIDARG;
    HRESULT hr = IAudioRenderClient_GetBuffer(s->render,(UINT32)frames,&out);
    if (FAILED(hr)) return hr;
    memcpy(out,bytes,(size_t)frames*4);
    return IAudioRenderClient_ReleaseBuffer(s->render,(UINT32)frames,0);
}
