/*
 * android_main.c - SDL3 entry on Android for The Cabin Factory (Unreal Engine 5.4).
 * SDLActivity calls SDL_main on its SDLThread with <game dir> <user dir>.
 */
#define _GNU_SOURCE
#include "w64.h"
#include <SDL3/SDL.h>
#include <android/log.h>
#include <android/native_window.h>
#include <jni.h>
#include <pthread.h>
#include <sys/stat.h>
#include <sys/system_properties.h>
#include <unistd.h>

void *hp_wsi_set_window(ANativeWindow *window);
int hp_wsi_has_window(void);
void hp_wsi_set_screen(uint32_t w, uint32_t h);
void hp_wsi_pause(int paused, int wait_ms);
void hp_dxvk_save_pipeline_cache(void) __attribute__((weak));
void hp_load_custom_vulkan_driver(const char *tempDir);
const char *hp_vk_driver_summary(void);
void w64_user32_set_screen(int w, int h);
void w64_user32_post_input(uint32_t msg, uint64_t wp, uint64_t lp);
void w64_user32_key_state(int vk, int down);
void w64_user32_mouse_pos(int x, int y);
void w64_user32_raw_mouse(int dx, int dy, uint16_t buttons, int16_t wheel);
void w64_user32_key(int vk, int down);
void w64_user32_click(int x, int y);
void w64_user32_hold_frames(int n);
unsigned long hp_present_count(void);
void w64_xinput_set(int idx, int connected, uint16_t buttons, uint8_t lt, uint8_t rt,
                    int16_t lx, int16_t ly, int16_t rx, int16_t ry);

void w64_shutdown(int code)
{
    w64_log("[android] exit %d", code);
    _exit(code);
}

static void env_from_property(void)
{
    char v[PROP_VALUE_MAX] = "";
    __system_property_get("debug.cabinfactory.env", v);
    if (!v[0]) return;
    char *save = NULL;
    for (char *t = strtok_r(v, ";", &save); t; t = strtok_r(NULL, ";", &save)) {
        char *eq = strchr(t, '=');
        if (!eq) continue;
        *eq = 0;
        setenv(t, eq + 1, 1);
        __android_log_print(ANDROID_LOG_INFO, "cabinfactory", "env %s=%s", t, eq + 1);
    }
}

static int g_rc = -1;
static void *game_thread(void *arg)
{
    (void)arg;
    if (w64_load(w64_gamedir)) { w64_log("[android] cannot load the game from %s", w64_gamedir); g_rc = 2; return NULL; }
    g_rc = w64_run_entry();
    w64_log("[android] game returned %d", g_rc);
    w64_shutdown(g_rc);
    return NULL;
}

static SDL_Window *g_win;
static SDL_AudioStream *g_astream;
static int g_ach = 2;
static pthread_mutex_t g_audio_mu = PTHREAD_MUTEX_INITIALIZER;

static void attach_surface(void)
{
    ANativeWindow *nw = SDL_GetPointerProperty(SDL_GetWindowProperties(g_win), SDL_PROP_WINDOW_ANDROID_WINDOW_POINTER, NULL);
    hp_wsi_set_window(nw);
    w64_log("[android] surface %p", (void *)nw);
}

#define WM_ACTIVATEAPP 0x001C

static bool SDLCALL app_lifecycle_watch(void *userdata, SDL_Event *e)
{
    (void)userdata;
    if (e->type == SDL_EVENT_WILL_ENTER_BACKGROUND) {
        if (g_astream) {
            SDL_PauseAudioStreamDevice(g_astream);
            SDL_ClearAudioStream(g_astream);
        }
        w64_user32_post_input(WM_ACTIVATEAPP, 0, 0);
        hp_wsi_pause(1, 2000);
        hp_wsi_set_window(NULL);
        if (hp_dxvk_save_pipeline_cache) hp_dxvk_save_pipeline_cache();
        w64_log("[android] paused (surface detached)");
    } else if (e->type == SDL_EVENT_DID_ENTER_FOREGROUND) {
        attach_surface();
        hp_wsi_pause(0, 0);
        if (g_astream) SDL_ResumeAudioStreamDevice(g_astream);
        w64_user32_post_input(WM_ACTIVATEAPP, 1, 0);
    }
    return true;
}

/* ---- audio: XAudio2.9 / WASAPI -> single smooth SDL3 stereo float stream ---- */
static int g_dev_frames = 1024;
int w64_audio_sink_open(int rate, int channels)
{
    pthread_mutex_lock(&g_audio_mu);
    if (g_astream) {
        pthread_mutex_unlock(&g_audio_mu);
        return 0;
    }
    const char *ll_env = getenv("W64_AUDIO_LL");
    int low_latency = (ll_env && *ll_env) ? atoi(ll_env) : 1;
    SDL_SetHint(SDL_HINT_ANDROID_LOW_LATENCY_AUDIO, low_latency ? "1" : "0");
    SDL_SetHint(SDL_HINT_AUDIO_DEVICE_SAMPLE_FRAMES, low_latency ? "512" : "1024");
    SDL_AudioSpec spec = { SDL_AUDIO_F32, channels, rate };
    g_astream = SDL_OpenAudioDeviceStream(SDL_AUDIO_DEVICE_DEFAULT_PLAYBACK, &spec, NULL, NULL);
    if (!g_astream) {
        w64_log("[android] audio: %s", SDL_GetError());
        pthread_mutex_unlock(&g_audio_mu);
        return -1;
    }
    g_ach = channels;
    SDL_AudioSpec dev_spec = { 0 };
    int dev_frames = 0;
    SDL_AudioDeviceID dev_id = SDL_GetAudioStreamDevice(g_astream);
    if (dev_id && SDL_GetAudioDeviceFormat(dev_id, &dev_spec, &dev_frames) && dev_frames > 0)
        g_dev_frames = dev_frames;
    w64_log("[android] audio opened: driver=%s dev=%dHz %dch frames=%d (req=%dHz %dch) ll=%d",
            SDL_GetCurrentAudioDriver() ? SDL_GetCurrentAudioDriver() : "?",
            dev_spec.freq, dev_spec.channels, g_dev_frames, rate, channels, low_latency);
    SDL_ResumeAudioStreamDevice(g_astream);
    pthread_mutex_unlock(&g_audio_mu);
    return 0;
}
void w64_audio_sink_write(const float *frames, int n) { if (g_astream) SDL_PutAudioStreamData(g_astream, frames, n * g_ach * (int)sizeof(float)); }
int w64_audio_sink_queued(void) { return g_astream ? SDL_GetAudioStreamQueued(g_astream) / (g_ach * (int)sizeof(float)) : 0; }
int w64_audio_sink_dev_frames(void) { return g_dev_frames; }

/* ---- gamepads -> XInput pad 0 (SDL hardware gamepad + on-screen PadView) ---- */
static SDL_Gamepad *g_pad;
static struct { uint16_t buttons; uint8_t lt, rt; int16_t lx, ly, rx, ry; } g_hw, g_vpad;
static pthread_mutex_t g_pad_mu = PTHREAD_MUTEX_INITIALIZER;
static int g_sw, g_sh;

static void pad_publish(void)
{
    pthread_mutex_lock(&g_pad_mu);
    #define PICK(f) (g_vpad.f ? g_vpad.f : g_hw.f)
    w64_xinput_set(0, 1, g_hw.buttons | g_vpad.buttons,
                   g_hw.lt > g_vpad.lt ? g_hw.lt : g_vpad.lt,
                   g_hw.rt > g_vpad.rt ? g_hw.rt : g_vpad.rt,
                   PICK(lx), PICK(ly), PICK(rx), PICK(ry));
    #undef PICK
    pthread_mutex_unlock(&g_pad_mu);
}

static uint16_t xbutton(int b)
{
    switch (b) {
    case SDL_GAMEPAD_BUTTON_SOUTH: return 0x1000; case SDL_GAMEPAD_BUTTON_EAST: return 0x2000;
    case SDL_GAMEPAD_BUTTON_WEST: return 0x4000; case SDL_GAMEPAD_BUTTON_NORTH: return 0x8000;
    case SDL_GAMEPAD_BUTTON_BACK: return 0x20; case SDL_GAMEPAD_BUTTON_START: return 0x10;
    case SDL_GAMEPAD_BUTTON_LEFT_STICK: return 0x40; case SDL_GAMEPAD_BUTTON_RIGHT_STICK: return 0x80;
    case SDL_GAMEPAD_BUTTON_LEFT_SHOULDER: return 0x100; case SDL_GAMEPAD_BUTTON_RIGHT_SHOULDER: return 0x200;
    case SDL_GAMEPAD_BUTTON_DPAD_UP: return 0x1; case SDL_GAMEPAD_BUTTON_DPAD_DOWN: return 0x2;
    case SDL_GAMEPAD_BUTTON_DPAD_LEFT: return 0x4; case SDL_GAMEPAD_BUTTON_DPAD_RIGHT: return 0x8;
    }
    return 0;
}

static int16_t inv(int16_t v) { return v == -32768 ? 32767 : (int16_t)-v; }

static void gamepad_event(const SDL_Event *e)
{
    switch (e->type) {
    case SDL_EVENT_GAMEPAD_ADDED:
        if (!g_pad) { g_pad = SDL_OpenGamepad(e->gdevice.which); w64_log("[android] gamepad %s", g_pad ? SDL_GetGamepadName(g_pad) : "?"); }
        break;
    case SDL_EVENT_GAMEPAD_REMOVED:
        if (g_pad && SDL_GetGamepadID(g_pad) == e->gdevice.which) { SDL_CloseGamepad(g_pad); g_pad = NULL; memset(&g_hw, 0, sizeof g_hw); }
        break;
    case SDL_EVENT_GAMEPAD_BUTTON_DOWN: case SDL_EVENT_GAMEPAD_BUTTON_UP: {
        uint16_t m = xbutton(e->gbutton.button);
        if (e->gbutton.down) g_hw.buttons |= m; else g_hw.buttons &= (uint16_t)~m;
        break;
    }
    case SDL_EVENT_GAMEPAD_AXIS_MOTION: {
        int16_t v = e->gaxis.value;
        switch (e->gaxis.axis) {
        case SDL_GAMEPAD_AXIS_LEFTX: g_hw.lx = v; break;
        case SDL_GAMEPAD_AXIS_LEFTY: g_hw.ly = inv(v); break;
        case SDL_GAMEPAD_AXIS_RIGHTX: g_hw.rx = v; break;
        case SDL_GAMEPAD_AXIS_RIGHTY: g_hw.ry = inv(v); break;
        case SDL_GAMEPAD_AXIS_LEFT_TRIGGER: g_hw.lt = (uint8_t)(v > 0 ? v >> 7 : 0); break;
        case SDL_GAMEPAD_AXIS_RIGHT_TRIGGER: g_hw.rt = (uint8_t)(v > 0 ? v >> 7 : 0); break;
        }
        break;
    }
    default: return;
    }
    pad_publish();
}

JNIEXPORT void JNICALL Java_ch_plum_cabinfactory_CabinActivity_nativeSetPad(JNIEnv *env, jclass cls, jint buttons, jint lt, jint rt,
                                                                            jint lx, jint ly, jint rx, jint ry)
{
    (void)env; (void)cls;
    pthread_mutex_lock(&g_pad_mu);
    g_vpad.buttons = (uint16_t)buttons; g_vpad.lt = (uint8_t)lt; g_vpad.rt = (uint8_t)rt;
    g_vpad.lx = (int16_t)lx; g_vpad.ly = (int16_t)ly; g_vpad.rx = (int16_t)rx; g_vpad.ry = (int16_t)ry;
    pthread_mutex_unlock(&g_pad_mu);
    pad_publish();
}

static void *tap_thread(void *arg)
{
    uint64_t packed = (uint64_t)(uintptr_t)arg;
    int px = (int)(uint32_t)(packed & 0xFFFFFFFFu);
    int py = (int)(uint32_t)(packed >> 32);
    w64_user32_click(px, py);
    return NULL;
}

JNIEXPORT void JNICALL Java_ch_plum_cabinfactory_CabinActivity_nativeTap(JNIEnv *env, jclass cls, jfloat x, jfloat y)
{
    (void)env; (void)cls;
    int px = (int)(x * (float)(g_sw > 0 ? g_sw : 1280));
    int py = (int)(y * (float)(g_sh > 0 ? g_sh : 720));
    uint64_t packed = (uint64_t)(uint32_t)px | ((uint64_t)(uint32_t)py << 32);
    pthread_t th;
    if (pthread_create(&th, NULL, tap_thread, (void *)(uintptr_t)packed) == 0) pthread_detach(th);
}

JNIEXPORT void JNICALL Java_ch_plum_cabinfactory_CabinActivity_nativeLook(JNIEnv *env, jclass cls, jfloat dx, jfloat dy)
{
    (void)env; (void)cls;
    int mx = (int)(dx * (float)(g_sw > 0 ? g_sw : 1280) * 1.2f);
    int my = (int)(dy * (float)(g_sh > 0 ? g_sh : 720) * 1.2f);
    if (mx || my) w64_user32_raw_mouse(mx, my, 0, 0);
}

static int vk_from_scancode(int sc)
{
    if (sc >= 4 && sc <= 29) return 'A' + (sc - 4);
    if (sc >= 30 && sc <= 38) return '1' + (sc - 30);
    if (sc == 39) return '0';
    if (sc >= 58 && sc <= 69) return 0x70 + (sc - 58);
    switch (sc) {
    case 40: return 0x0D; case 41: return 0x1B; case 42: return 0x08; case 43: return 0x09; case 44: return 0x20;
    case 45: return 0xBD; case 46: return 0xBB; case 47: return 0xDB; case 48: return 0xDD; case 49: return 0xDC;
    case 51: return 0xBA; case 52: return 0xDE; case 53: return 0xC0; case 54: return 0xBC; case 55: return 0xBE;
    case 56: return 0xBF; case 57: return 0x14;
    case 73: return 0x2D; case 74: return 0x24; case 75: return 0x21; case 76: return 0x2E; case 77: return 0x23;
    case 78: return 0x22; case 79: return 0x27; case 80: return 0x25; case 81: return 0x28; case 82: return 0x26;
    case 224: case 228: return 0x11;
    case 225: case 229: return 0x10;
    case 226: case 230: return 0x12;
    }
    return 0;
}

static void key(const SDL_KeyboardEvent *k)
{
    int vk = vk_from_scancode(k->scancode);
    if (vk) w64_user32_key(vk, k->type == SDL_EVENT_KEY_DOWN);
}

static void mkdirs(const char *path)
{
    char buf[1400];
    snprintf(buf, sizeof buf, "%s", path);
    for (char *p = buf + 1; *p; p++) {
        if (*p == '/') { *p = '\0'; mkdir(buf, 0777); *p = '/'; }
    }
    mkdir(buf, 0777);
}

/* Refresh Engine.ini on every launch (UE5 deletes it after startup flush) to keep TAA
 * (r.AntiAliasingMethod=2), static MetaHuman Groom hair (r.HairStrands.Simulation=0), and
 * mobile-friendly startup renderer settings (disable VSMs, MeshSDF Lumen traces, HairStrands
 * voxelization/4x MSAA, motion blur/DoF/lens flare) active.
 * Also seed Scalability.ini + balanced 60 fps Lumen High defaults in GameUserSettings.ini,
 * with a one-time upgrade migration (.cfg_perf_v2) for earlier v0.1.0-0.1.2 installs. */
static void write_scalability_ini(const char *dir)
{
    char p[1500];
    snprintf(p, sizeof p, "%s/Scalability.ini", dir);
    FILE *sf = fopen(p, "w");
    if (!sf) return;
    fputs(
        "[GlobalIlluminationQuality@2]\n"
        "r.Lumen.DiffuseIndirect.Allow=1\n"
        "r.Lumen.TraceMeshSDFs=0\n"
        "r.Lumen.ScreenProbeGather.DownsampleFactor=32\n"
        "r.Lumen.ScreenProbeGather.TracingOctahedronResolution=4\n"
        "r.Lumen.ScreenProbeGather.ScreenTraces=1\n"
        "r.Lumen.ScreenProbeGather.ScreenTraces.HZBTraversal.FullResDepth=0\n"
        "r.Lumen.ScreenProbeGather.ShortRangeAO=0\n"
        "r.Lumen.ScreenProbeGather.RadianceCache.ProbeResolution=16\n"
        "r.Lumen.ScreenProbeGather.RadianceCache.NumProbesToTraceBudget=100\n"
        "r.Lumen.ScreenProbeGather.SpatialFilterNumPasses=1\n"
        "r.Lumen.ScreenProbeGather.Temporal.MaxFramesAccumulated=16\n"
        "r.Lumen.ScreenProbeGather.ImportanceSample=0\n"
        "r.LumenScene.Radiosity.ProbeSpacing=8\n"
        "r.LumenScene.Radiosity.HemisphereProbeResolution=2\n"
        "r.LumenScene.Radiosity.SpatialFilterProbes.KernelSize=0\n"
        "r.LumenScene.DirectLighting.UpdateFactor=64\n"
        "r.LumenScene.Radiosity.UpdateFactor=64\n"
        "r.LumenScene.SurfaceCache.CardCaptureRefreshFraction=0.05\n"
        "r.LumenScene.Lighting.MaxLightsPerTile=4\n"
        "r.Lumen.DiffuseIndirect.AsyncCompute=0\n"
        "\n"
        "[ReflectionQuality@2]\n"
        "r.Lumen.Reflections.Allow=1\n"
        "r.Lumen.Reflections.DownsampleFactor=4\n"
        "r.Lumen.Reflections.MaxRoughnessToTrace=0.50\n"
        "r.Lumen.Reflections.MaxRoughnessToTraceForFoliage=0.0\n"
        "r.Lumen.Reflections.ScreenTraces=1\n"
        "r.Lumen.Reflections.Temporal=1\n"
        "r.Lumen.Reflections.AsyncCompute=0\n"
        "r.Lumen.TranslucencyReflections.FrontLayer.Allow=0\n"
        "\n"
        "[ShadowQuality@1]\n"
        "r.Shadow.Virtual.MaxPhysicalPages=512\n"
        "r.Shadow.Virtual.ResolutionLodBiasLocal=2.0\n"
        "r.Shadow.Virtual.ResolutionLodBiasDirectional=2.0\n"
        "r.Shadow.Virtual.SMRT.RayCountLocal=1\n"
        "r.Shadow.Virtual.SMRT.SamplesPerRayLocal=1\n"
        "r.Shadow.Virtual.SMRT.RayCountDirectional=1\n"
        "r.Shadow.Virtual.SMRT.SamplesPerRayDirectional=1\n"
        "r.Shadow.MaxResolution=1024\n"
        "r.Shadow.MaxCSMResolution=1024\n"
        "r.Shadow.CSM.MaxCascades=2\n"
        "r.Shadow.DistanceScale=0.7\n"
        "r.Shadow.RadiusThreshold=0.05\n"
        "r.ContactShadows=0\n"
        "r.CapsuleShadows=0\n"
        "\n"
        "[PostProcessQuality@1]\n"
        "r.MotionBlurQuality=0\n"
        "r.AmbientOcclusionLevels=0\n"
        "r.DepthOfFieldQuality=0\n"
        "r.LensFlareQuality=0\n"
        "r.BloomQuality=2\n"
        "r.SceneColorFringeQuality=0\n"
        "r.Tonemapper.GrainQuantization=0\n"
        "r.FastBlurThreshold=2\n"
        "r.SSR.Quality=0\n"
        "\n"
        "[EffectsQuality@1]\n"
        "r.VolumetricFog.GridPixelSize=16\n"
        "r.VolumetricFog.GridSizeZ=32\n"
        "r.VolumetricFog.TemporalReprojection=0\n"
        "r.RefractionQuality=0\n"
        "r.TranslucencyLightingVolumeDim=32\n"
        "\n"
        "[ShadingQuality@1]\n"
        "r.HairStrands.Visibility.MSAA.SamplePerPixel=1\n"
        "r.HairStrands.SkyLighting.SampleCount=2\n"
        "r.HairStrands.DeepShadow.SuperSampling=0\n"
        "r.HairStrands.Voxelization=0\n"
        "r.MaxAnisotropy=4\n"
        "r.Nanite.MaxPixelsPerEdge=2\n", sf);
    fclose(sf);
}

static void write_default_gus(const char *gus_path, int sw, int sh)
{
    FILE *gf = fopen(gus_path, "w");
    if (!gf) return;
    fprintf(gf,
        "[ScalabilityGroups]\r\n"
        "sg.ResolutionQuality=67\r\n"
        "sg.ViewDistanceQuality=2\r\n"
        "sg.AntiAliasingQuality=2\r\n"
        "sg.ShadowQuality=1\r\n"
        "sg.GlobalIlluminationQuality=2\r\n"
        "sg.ReflectionQuality=2\r\n"
        "sg.PostProcessQuality=1\r\n"
        "sg.TextureQuality=2\r\n"
        "sg.EffectsQuality=1\r\n"
        "sg.FoliageQuality=1\r\n"
        "sg.ShadingQuality=1\r\n\r\n"
        "[/Script/Engine.GameUserSettings]\r\n"
        "bUseVSync=False\r\n"
        "ResolutionSizeX=%d\r\n"
        "ResolutionSizeY=%d\r\n"
        "LastUserConfirmedResolutionSizeX=%d\r\n"
        "LastUserConfirmedResolutionSizeY=%d\r\n"
        "FullscreenMode=2\r\n"
        "FrameRateLimit=60.000000\r\n",
        sw, sh, sw, sh);
    fclose(gf);
}

static void migrate_gus_perf(const char *gus_path, const char *dir, const char *userdir, int sw, int sh)
{
    char marker[1500];
    snprintf(marker, sizeof marker, "%s/.cfg_perf_v3", userdir);
    if (access(marker, F_OK) == 0) return;
    write_scalability_ini(dir);
    write_default_gus(gus_path, sw, sh);
    FILE *mf = fopen(marker, "w");
    if (mf) { fputs("1\n", mf); fclose(mf); }
}

static void seed_ue5_config(const char *userdir, int sw, int sh)
{
    char dir[1400], p[1500];
    snprintf(dir, sizeof dir, "%s/C/Users/Player/AppData/Local/CabinFactory/Saved/Config/Windows", userdir);
    mkdirs(dir);
    int aa = 2;
    const char *aa_env = getenv("W64_AA_METHOD");
    if (aa_env && *aa_env) aa = atoi(aa_env);
    int hair_sim = 0;
    const char *hs_env = getenv("W64_HAIR_SIM");
    if (hs_env && *hs_env) hair_sim = atoi(hs_env);
    snprintf(p, sizeof p, "%s/Engine.ini", dir);
    FILE *ef = fopen(p, "w");
    if (ef) {
        fprintf(ef, "[/Script/Engine.RendererSettings]\n");
        if (aa >= 0 && aa <= 3) fprintf(ef, "r.AntiAliasingMethod=%d\n", aa);
        if (hair_sim == 0) fprintf(ef, "r.HairStrands.Simulation=0\n");
        fputs(
            "r.Lumen.TraceMeshSDFs=0\n"
            "r.Lumen.DiffuseIndirect.AsyncCompute=0\n"
            "r.Lumen.Reflections.AsyncCompute=0\n"
            "r.HairStrands.Visibility.MSAA.SamplePerPixel=1\n"
            "r.HairStrands.Voxelization=0\n"
            "r.MotionBlurQuality=0\n"
            "r.DepthOfFieldQuality=0\n"
            "r.LensFlareQuality=0\n"
            "r.SceneColorFringeQuality=0\n"
            "r.AmbientOcclusionLevels=0\n"
            "r.Nanite.MaxPixelsPerEdge=2\n", ef);
        fclose(ef);
    }
    snprintf(p, sizeof p, "%s/Scalability.ini", dir);
    if (access(p, F_OK) != 0) write_scalability_ini(dir);
    snprintf(p, sizeof p, "%s/GameUserSettings.ini", dir);
    if (access(p, F_OK) != 0) {
        write_default_gus(p, sw, sh);
        char marker[1500];
        snprintf(marker, sizeof marker, "%s/.cfg_perf_v3", userdir);
        FILE *mf = fopen(marker, "w");
        if (mf) { fputs("1\n", mf); fclose(mf); }
    } else {
        migrate_gus_perf(p, dir, userdir, sw, sh);
    }
}

__attribute__((visibility("default"))) int SDL_main(int argc, char *argv[])
{
    env_from_property();
    snprintf(w64_gamedir, sizeof w64_gamedir, "%s", argc > 1 ? argv[1] : "/sdcard/Android/data/ch.plum.cabinfactory/files/game");
    snprintf(w64_userdir, sizeof w64_userdir, "%s", argc > 2 ? argv[2] : "/sdcard/Android/data/ch.plum.cabinfactory/files/user");
    mkdir(w64_userdir, 0777);
    setenv("DXVK_STATE_CACHE_PATH", w64_userdir, 0);
    if (!getenv("DXVK_CONFIG_FILE")) {
        char confp[1200];
        snprintf(confp, sizeof confp, "%s/dxvk.conf", w64_userdir);
        FILE *cf = fopen(confp, "w");
        if (cf) {
            fputs(
                "d3d11.disableMsaa = True\n"
                "d3d11.relaxedBarriers = True\n"
                "d3d11.floatControls = False\n"
                "d3d11.constantBufferRangeCheck = False\n", cf);
            fclose(cf);
            setenv("DXVK_CONFIG_FILE", confp, 0);
        }
    }
    char logp[1200];
    snprintf(logp, sizeof logp, "%s/runtime.log", w64_userdir);
    unlink(logp);
    setenv("W64_LOGFILE", logp, 0);
    {
        const char *cache_dir = getenv("HP_CACHE_DIR");
        char vk_tmp[1200], boot_m[1200], fb_m[1200];
        snprintf(vk_tmp, sizeof vk_tmp, "%s/vk_tmp", (cache_dir && *cache_dir) ? cache_dir : w64_userdir);
        mkdir(vk_tmp, 0777);
        snprintf(boot_m, sizeof boot_m, "%s/.vk_boot_pending", w64_userdir);
        snprintf(fb_m, sizeof fb_m, "%s/.vk_boot_fallback", w64_userdir);
        setenv("HP_VK_BOOT_MARKER", boot_m, 1);
        setenv("HP_VK_FALLBACK_MARKER", fb_m, 1);
        hp_load_custom_vulkan_driver(vk_tmp);
        const char *vks = hp_vk_driver_summary();
        w64_log("[vulkan] %s", vks ? vks : "unknown");
        char vkp[1200];
        snprintf(vkp, sizeof vkp, "%s/vk_driver_last.txt", w64_userdir);
        FILE *vf = fopen(vkp, "w");
        if (vf) { fprintf(vf, "%s\n", vks ? vks : "unknown"); fclose(vf); }
    }
    if (getenv("W64_TRACE")) w64_trace = atoi(getenv("W64_TRACE"));
    { extern int g_eh_trace; if (getenv("W64_EH_TRACE")) g_eh_trace = 1; }
    if (chdir(w64_gamedir)) {}

    SDL_SetHint(SDL_HINT_ORIENTATIONS, "LandscapeLeft LandscapeRight");
    if (!SDL_Init(SDL_INIT_VIDEO | SDL_INIT_EVENTS | SDL_INIT_AUDIO | SDL_INIT_GAMEPAD)) { w64_log("[android] SDL_Init: %s", SDL_GetError()); return 1; }
    g_win = SDL_CreateWindow("The Cabin Factory", 0, 0, SDL_WINDOW_FULLSCREEN);
    if (!g_win) { w64_log("[android] SDL_CreateWindow: %s", SDL_GetError()); return 1; }
    SDL_GetWindowSizeInPixels(g_win, &g_sw, &g_sh);
    const char *rs = getenv("W64_RENDER_SIZE");
    if (rs) sscanf(rs, "%dx%d", &g_sw, &g_sh);
    if (g_sw < g_sh) { int t = g_sw; g_sw = g_sh; g_sh = t; }
    seed_ue5_config(w64_userdir, g_sw, g_sh);
    w64_user32_set_screen(g_sw, g_sh);
    hp_wsi_set_screen((uint32_t)g_sw, (uint32_t)g_sh);
    char scr[32];
    snprintf(scr, sizeof scr, "%dx%d", g_sw, g_sh);
    setenv("W64_SCREEN", scr, 1);
    if (!getenv("W64_ARGS")) {
        char args[128];
        snprintf(args, sizeof args, "-d3d11 -nosplash -windowed -ResX=%d -ResY=%d", g_sw, g_sh);
        setenv("W64_ARGS", args, 1);
    }
    w64_log("[android] game %s user %s screen %dx%d args=%s", w64_gamedir, w64_userdir, g_sw, g_sh, getenv("W64_ARGS"));
    attach_surface();
    SDL_AddEventWatch(app_lifecycle_watch, NULL);
    pad_publish();

    pthread_attr_t at;
    pthread_attr_init(&at);
    pthread_attr_setstacksize(&at, 64u << 20);
    pthread_t th;
    if (pthread_create(&th, &at, game_thread, NULL)) { w64_log("[android] pthread_create failed"); return 1; }

    for (;;) {
        SDL_Event e;
        if (!SDL_WaitEventTimeout(&e, 200)) continue;
        switch (e.type) {
        case SDL_EVENT_KEY_DOWN: case SDL_EVENT_KEY_UP:
            key(&e.key);
            break;
        case SDL_EVENT_GAMEPAD_ADDED: case SDL_EVENT_GAMEPAD_REMOVED: case SDL_EVENT_GAMEPAD_BUTTON_DOWN:
        case SDL_EVENT_GAMEPAD_BUTTON_UP: case SDL_EVENT_GAMEPAD_AXIS_MOTION:
            gamepad_event(&e);
            break;
        case SDL_EVENT_WINDOW_RESTORED:
        case SDL_EVENT_WINDOW_SHOWN:
        case SDL_EVENT_WINDOW_EXPOSED:
            if (!hp_wsi_has_window()) {
                attach_surface();
                if (hp_wsi_has_window()) {
                    hp_wsi_pause(0, 0);
                    w64_user32_post_input(WM_ACTIVATEAPP, 1, 0);
                }
            }
            break;
        case SDL_EVENT_TERMINATING:
        case SDL_EVENT_QUIT:
            w64_shutdown(0);
            break;
        default:
            break;
        }
    }
    return 0;
}
