// Windows SDK C++/WinRT boundary for the desktop JVM. This DLL does not access
// files or own a player. Open, update and close are called on the same MTA thread.
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <roapi.h>
#include <winrt/Windows.Foundation.h>
#include <winrt/Windows.Media.h>
#include <SystemMediaTransportControlsInterop.h>
#include <chrono>
#include <cstdint>
#include <memory>
#include <mutex>

namespace {
using namespace winrt;
using namespace winrt::Windows::Media;
using namespace std::chrono;
using Callback = void(__cdecl*)(int, int64_t, int64_t);
enum Command : int { Play = 1, Pause = 2, Previous = 3, Next = 4, Seek = 5 };

// The handlers only retain this gate. Closing waits for any in-flight callback;
// a late OS event cannot call a released JVM function pointer.
struct Gate {
    std::mutex mutex;
    Callback callback = nullptr;
    int64_t token = 0;

    void emit(int command, int64_t position = 0) noexcept {
        std::scoped_lock lock(mutex);
        if (callback && token) callback(command, position, token);
    }
};

struct Session {
    std::shared_ptr<Gate> gate = std::make_shared<Gate>();
    SystemMediaTransportControls controls{nullptr};
    SystemMediaTransportControls::ButtonPressed_revoker buttons;
    SystemMediaTransportControls::PlaybackPositionChangeRequested_revoker seek;

    void open(HWND window, Callback callback) {
        auto factory = get_activation_factory<SystemMediaTransportControls, ISystemMediaTransportControlsInterop>();
        check_hresult(factory->GetForWindow(window, guid_of<SystemMediaTransportControls>(), put_abi(controls)));
        controls.IsEnabled(false);
        controls.IsPlayEnabled(true);
        controls.IsPauseEnabled(true);
        controls.IsStopEnabled(true);
        controls.IsPreviousEnabled(true);
        controls.IsNextEnabled(true);
        gate->callback = callback;
        buttons = controls.ButtonPressed(auto_revoke, [sink = gate](auto const&, auto const& args) {
            using Button = SystemMediaTransportControlsButton;
            switch (args.Button()) {
                case Button::Play: sink->emit(Play); break;
                case Button::Pause:
                case Button::Stop: sink->emit(Pause); break;
                case Button::Previous: sink->emit(Previous); break;
                case Button::Next: sink->emit(Next); break;
                default: break;
            }
        });
        seek = controls.PlaybackPositionChangeRequested(auto_revoke, [sink = gate](auto const&, auto const& args) {
            sink->emit(Seek, duration_cast<milliseconds>(args.RequestedPlaybackPosition()).count());
        });
    }

    void update(int64_t token, wchar_t const* title, wchar_t const* artist, wchar_t const* album,
                int status, int64_t duration, int64_t position) {
        if (title) {
            auto display = controls.DisplayUpdater();
            display.ClearAll();
            display.Type(MediaPlaybackType::Music);
            auto song = display.MusicProperties();
            song.Title(title);
            song.Artist(artist);
            song.AlbumTitle(album);
            display.Update();
            std::scoped_lock lock(gate->mutex);
            gate->token = token;
        }
        if (status >= 0) {
            controls.PlaybackStatus(status == 2 ? MediaPlaybackStatus::Changing :
                status == 1 ? MediaPlaybackStatus::Playing : MediaPlaybackStatus::Paused);
        }
        SystemMediaTransportControlsTimelineProperties timeline;
        timeline.StartTime(milliseconds(0));
        timeline.MinSeekTime(milliseconds(0));
        timeline.Position(milliseconds(position));
        timeline.EndTime(milliseconds(duration));
        timeline.MaxSeekTime(milliseconds(duration));
        controls.UpdateTimelineProperties(timeline);
        if (title) controls.IsEnabled(true);
    }

    ~Session() noexcept {
        {
            std::scoped_lock lock(gate->mutex);
            gate->callback = nullptr;
        }
        buttons.revoke();
        seek.revoke();
        if (controls) {
            try { controls.IsEnabled(false); } catch (...) {}
            try { controls.PlaybackStatus(MediaPlaybackStatus::Closed); } catch (...) {}
            try { controls.DisplayUpdater().ClearAll(); } catch (...) {}
        }
    }
};
}

#define API extern "C" __declspec(dllexport) HRESULT __cdecl

API mediaOpen(HWND window, Callback callback, Session** session) noexcept {
    if (!session || !window || !callback) return E_INVALIDARG;
    *session = nullptr;
    HRESULT result = RoInitialize(RO_INIT_MULTITHREADED);
    if (FAILED(result)) return result;
    try {
        auto active = std::make_unique<Session>();
        active->open(window, callback);
        *session = active.release();
        return S_OK;
    } catch (...) {
        result = winrt::to_hresult();
        RoUninitialize();
        return result;
    }
}

API mediaUpdate(Session* session, int64_t token, wchar_t const* title, wchar_t const* artist,
                wchar_t const* album, int status, int64_t duration, int64_t position) noexcept {
    if (!session || token <= 0 || duration < 0 || position < 0 || position > duration) return E_INVALIDARG;
    try {
        session->update(token, title, artist, album, status, duration, position);
        return S_OK;
    } catch (...) {
        return winrt::to_hresult();
    }
}

API mediaClose(Session* session) noexcept {
    if (!session) return E_INVALIDARG;
    delete session;
    RoUninitialize();
    return S_OK;
}
