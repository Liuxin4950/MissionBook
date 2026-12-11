#include <windows.h>
#include <shellapi.h>
#include <windowsx.h>
#include <algorithm>
#include <iostream>
#include <memory>
#include <string>
#include <vector>
#include "../../../windows/runner/windows_system_tray.h"
namespace {
constexpr UINT kActivate = WM_APP + 72;
constexpr UINT_PTR kRetry = 0x4D425452;
struct State {
  bool add = true, version = true, alive = true, menu = false;
  UINT command = 0;
  int x = 0, y = 0, timers = 0, kills = 0;
  std::vector<DWORD> operations;
  std::vector<UINT> messages;
  void (*during_menu)() = nullptr;
} state;
int failures = 0;
void Check(bool ok, const char* text) {
  if (!ok) { ++failures; std::cerr << "FAIL: " << text << '\n'; }
}
BOOL WINAPI FakeNotify(DWORD op, PNOTIFYICONDATAW data) {
  state.operations.push_back(op);
  Check(data->uID == 1 && data->hWnd, "stable icon identity");
  if (op == NIM_ADD) {
    Check(data->hIcon && std::wstring(data->szTip) == L"MissionBook", "icon and tooltip");
    Check(data->uCallbackMessage == WindowsSystemTray::kCallbackMessage, "callback id");
    return state.add;
  }
  if (op == NIM_SETVERSION) {
    Check(data->uVersion == NOTIFYICON_VERSION_4, "version negotiation");
    return state.version;
  }
  return TRUE;
}
BOOL WINAPI FakePost(HWND, UINT msg, WPARAM, LPARAM) { state.messages.push_back(msg); return TRUE; }
BOOL WINAPI FakeForeground(HWND) { return TRUE; }
BOOL WINAPI FakeWindow(HWND) { return state.alive; }
UINT_PTR WINAPI FakeTimer(HWND, UINT_PTR id, UINT period, TIMERPROC) {
  Check(id == kRetry && period == 5000, "retry interval"); ++state.timers; return id;
}
BOOL WINAPI FakeKillTimer(HWND, UINT_PTR id) { Check(id == kRetry, "owned timer"); ++state.kills; return TRUE; }
HRESULT WINAPI FakeRect(const NOTIFYICONIDENTIFIER*, RECT* rect) { *rect = {20, 30, 40, 50}; return S_OK; }
BOOL WINAPI FakeCursor(POINT* point) { *point = {70, 80}; return TRUE; }
BOOL WINAPI FakePopup(HMENU menu, UINT flags, int x, int y, int, HWND, const RECT*) {
  state.x = x; state.y = y;
  wchar_t first[80]{}, last[80]{};
  GetMenuStringW(menu, 0, first, 80, MF_BYPOSITION);
  GetMenuStringW(menu, 2, last, 80, MF_BYPOSITION);
  state.menu = GetMenuItemCount(menu) == 3 && std::wstring(first) == L"打开主窗口(&O)" &&
      std::wstring(last) == L"退出 MissionBook(&X)" && GetMenuDefaultItem(menu, FALSE, 0) == 1 &&
      (flags & TPM_RETURNCMD) && (flags & TPM_NONOTIFY);
  if (state.during_menu) state.during_menu();
  return static_cast<BOOL>(state.command);
}
}
// 只替换系统副作用；以下直接编译生产类，断言对外行为与清理顺序。
#define Shell_NotifyIconW FakeNotify
#define PostMessageW FakePost
#define SetForegroundWindow FakeForeground
#define IsWindow FakeWindow
#define SetTimer FakeTimer
#define KillTimer FakeKillTimer
#define Shell_NotifyIconGetRect FakeRect
#define GetCursorPos FakeCursor
#define TrackPopupMenu FakePopup
#include "../../../windows/runner/windows_system_tray.cpp"
#undef Shell_NotifyIconW
#undef PostMessageW
#undef SetForegroundWindow
#undef IsWindow
#undef SetTimer
#undef KillTimer
#undef Shell_NotifyIconGetRect
#undef GetCursorPos
#undef TrackPopupMenu
namespace {
HWND Window() { return reinterpret_cast<HWND>(static_cast<UINT_PTR>(1)); }
LPARAM Event(UINT event, UINT id = 1) { return MAKELPARAM(event, id); }
bool Posted(UINT msg) { return std::find(state.messages.begin(), state.messages.end(), msg) != state.messages.end(); }
std::unique_ptr<WindowsSystemTray> nested;
void CloseInMenu() { nested.reset(); state.alive = false; }
}
int main() {
  {
    WindowsSystemTray tray(Window(), kActivate);
    Check(state.operations.size() == 2, "add then negotiate");
    tray.HandleMessage(WindowsSystemTray::kCallbackMessage, 0, Event(NIN_SELECT));
    Check(Posted(kActivate), "mouse opens"); state.messages.clear();
    tray.HandleMessage(WindowsSystemTray::kCallbackMessage, 0, Event(NIN_KEYSELECT));
    Check(Posted(kActivate), "keyboard opens");
    Check(!tray.HandleMessage(WindowsSystemTray::kCallbackMessage, 0, Event(NIN_SELECT, 2)), "foreign icon ignored");
    Check(!tray.HandleMessage(WM_TIMER, 42, 0), "foreign timer ignored");
  }
  Check(state.operations.back() == NIM_DELETE, "icon removed on destruction");
  state = {};
  {
    WindowsSystemTray tray(Window(), kActivate); state.command = 1;
    tray.HandleMessage(WindowsSystemTray::kCallbackMessage, MAKELPARAM(-120, 240), Event(WM_CONTEXTMENU));
    Check(state.menu && state.x == -120 && state.y == 240, "native menu and negative monitor coordinates");
    Check(Posted(kActivate) && Posted(WM_NULL), "open and menu dismissal");
    state.command = 2; state.messages.clear();
    tray.HandleMessage(WindowsSystemTray::kCallbackMessage, 0, Event(WM_CONTEXTMENU));
    Check(Posted(WM_CLOSE) && !Posted(kActivate), "exit uses normal close");
    state.command = 0; state.messages.clear();
    tray.HandleMessage(WindowsSystemTray::kCallbackMessage, MAKELPARAM(-1, -1), Event(WM_CONTEXTMENU));
    Check(!Posted(WM_CLOSE) && !Posted(kActivate), "cancel keeps running");
    Check(state.x == 20 && state.y == 50, "keyboard menu anchor");
  }
  state = {}; state.version = false;
  {
    WindowsSystemTray tray(Window(), kActivate);
    tray.HandleMessage(WindowsSystemTray::kCallbackMessage, 1, WM_LBUTTONUP);
    Check(Posted(kActivate), "legacy click fallback"); state.command = 2;
    tray.HandleMessage(WindowsSystemTray::kCallbackMessage, 1, WM_RBUTTONUP);
    Check(Posted(WM_CLOSE) && state.x == 70, "legacy context fallback");
  }
  state = {}; state.add = false;
  {
    WindowsSystemTray tray(Window(), kActivate);
    Check(state.timers == 1, "failed add retries");
    tray.HandleMessage(WM_TIMER, kRetry, 0); Check(state.timers == 1, "single retry timer");
    state.add = true; tray.HandleMessage(WM_TIMER, kRetry, 0);
    Check(state.kills == 1, "retry success stops timer");
    Check(!tray.HandleMessage(WM_TIMER, kRetry, 0), "stale timer ignored");
  }
  state = {}; state.add = false;
  { WindowsSystemTray tray(Window(), kActivate); }
  Check(state.kills == 1 && state.operations.back() != NIM_DELETE, "failed add cleanup");
  state = {};
  {
    WindowsSystemTray tray(Window(), kActivate); const size_t before = state.operations.size();
    tray.HandleMessage(RegisterWindowMessageW(L"TaskbarCreated"), 0, 0);
    Check(state.operations.size() == before + 2 && state.operations[before] == NIM_ADD &&
          state.operations.back() == NIM_SETVERSION, "Explorer recovery renegotiates");
  }
  state = {}; nested = std::make_unique<WindowsSystemTray>(Window(), kActivate);
  state.during_menu = CloseInMenu; state.command = 2;
  nested->HandleMessage(WindowsSystemTray::kCallbackMessage, 0, Event(WM_CONTEXTMENU));
  Check(!nested && state.messages.empty(), "destroyed menu owner ignored");
  std::cout << "scenarios=7 failures=" << failures << '\n';
  return failures == 0 ? 0 : 1;
}
