#include <windows.h>
#include <shellapi.h>
#include <iostream>
#include <memory>
#include <string>
#include "../../../windows/runner/windows_system_tray.h"
// 仅在隔离烟测记录真实 Shell API 结果，不替换系统调用。
BOOL TraceNotifyIcon(DWORD command, PNOTIFYICONDATAW data) {
  SetLastError(0);
  const BOOL result = Shell_NotifyIconW(command, data);
  const DWORD error = GetLastError();
  std::cout << "notifyCommand=" << command << " result=" << result
            << " error=" << error << " icon=" << data->hIcon << "\n";
  SetLastError(error);
  return result;
}
#define Shell_NotifyIconW TraceNotifyIcon
#include "../../../windows/runner/windows_system_tray.cpp"
#undef Shell_NotifyIconW
namespace {
constexpr UINT kActivate = WM_APP + 72;
std::unique_ptr<WindowsSystemTray> tray;
int failures = 0, menus = 0;
void Check(bool ok, const char* text) { if (!ok) { ++failures; std::cerr << "FAIL: " << text << '\n'; } }
LRESULT CALLBACK WindowProc(HWND window, UINT msg, WPARAM wp, LPARAM lp) {
  if (tray && tray->HandleMessage(msg, wp, lp)) return 0;
  if (msg == kActivate) { ShowWindow(window, SW_RESTORE); SetForegroundWindow(window); return 0; }
  if (msg == WM_INITMENUPOPUP) {
    wchar_t label[80]{};
    const auto menu = reinterpret_cast<HMENU>(wp);
    GetMenuStringW(menu, 2, label, 80, MF_BYPOSITION);
    Check(GetMenuItemCount(menu) == 3 && std::wstring(label) == L"退出 MissionBook(&X)", "real native menu contents");
    ++menus;
    PostMessageW(window, WM_CANCELMODE, 0, 0);
    return 0;
  }
  if (msg == WM_TIMER && wp == 1) { EndMenu(); PostMessageW(window, WM_CLOSE, 0, 0); return 0; }
  if (msg == WM_DESTROY) { tray.reset(); PostQuitMessage(0); return 0; }
  return DefWindowProcW(window, msg, wp, lp);
}
void Drain() { MSG msg{}; while (PeekMessageW(&msg, nullptr, 0, 0, PM_REMOVE)) { TranslateMessage(&msg); DispatchMessageW(&msg); } }
}
int main() {
  const auto dumpToken = [](HANDLE process, const char* label) {
    HANDLE token = nullptr; DWORD bytes = 0;
    if (!OpenProcessToken(process, TOKEN_QUERY, &token)) {
      std::cout << label << " tokenError=" << GetLastError() << "\n"; return;
    }
    GetTokenInformation(token, TokenIntegrityLevel, nullptr, 0, &bytes);
    auto buffer = std::make_unique<BYTE[]>(bytes);
    if (GetTokenInformation(token, TokenIntegrityLevel, buffer.get(), bytes, &bytes)) {
      const auto level = reinterpret_cast<TOKEN_MANDATORY_LABEL*>(buffer.get());
      const auto count = *GetSidSubAuthorityCount(level->Label.Sid);
      std::cout << label << " integrityRid=" << *GetSidSubAuthority(level->Label.Sid, count - 1);
    }
    DWORD appContainer = 0, uiAccess = 0;
    GetTokenInformation(token, TokenIsAppContainer, &appContainer, sizeof(appContainer), &bytes);
    GetTokenInformation(token, TokenUIAccess, &uiAccess, sizeof(uiAccess), &bytes);
    std::cout << " restricted=" << IsTokenRestricted(token) << " appContainer=" << appContainer << " uiAccess=" << uiAccess << "\n";
    CloseHandle(token);
  };
  dumpToken(GetCurrentProcess(), "smoke");
  DWORD explorerPid = 0;
  GetWindowThreadProcessId(FindWindowW(L"Shell_TrayWnd", nullptr), &explorerPid);
  HANDLE explorer = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, explorerPid);
  if (explorer) { dumpToken(explorer, "explorer"); CloseHandle(explorer); }
  DWORD session = 0; ProcessIdToSessionId(GetCurrentProcessId(), &session);
  wchar_t desktop[256]{}; DWORD needed = 0;
  GetUserObjectInformationW(GetThreadDesktop(GetCurrentThreadId()), UOI_NAME, desktop, sizeof(desktop), &needed);
  std::wcout << L"session=" << session << L" desktop=" << desktop
             << L" shell=" << GetShellWindow() << L" tray=" << FindWindowW(L"Shell_TrayWnd", nullptr) << L"\n";
  const HINSTANCE instance = GetModuleHandleW(nullptr);
  WNDCLASSW wc{}; wc.lpfnWndProc = WindowProc; wc.hInstance = instance;
  wc.lpszClassName = L"MissionBookTraySmoke"; wc.hCursor = LoadCursor(nullptr, IDC_ARROW);
  Check(RegisterClassW(&wc) != 0, "register isolated window");
  HWND window = CreateWindowW(wc.lpszClassName, L"MissionBook 托盘隔离验收", WS_OVERLAPPEDWINDOW,
                              60, 60, 500, 200, nullptr, nullptr, instance, nullptr);
  if (!window) return 2;
  HANDLE mutex = CreateMutexW(nullptr, FALSE, L"Local\\MissionBook.TraySmoke.SingleInstance");
  Check(mutex != nullptr && GetLastError() != ERROR_ALREADY_EXISTS, "isolated mutex");
  ShowWindow(window, SW_SHOW); tray = std::make_unique<WindowsSystemTray>(window, kActivate);
  SetTimer(window, 1, 5000, nullptr);
  NOTIFYICONIDENTIFIER id{}; id.cbSize = sizeof(id); id.hWnd = window; id.uID = 1;
  RECT icon{};
  const HRESULT registered = Shell_NotifyIconGetRect(&id, &icon);
  std::cout << "iconRectHresult=" << std::hex << registered << std::dec << " lastError=" << GetLastError() << "\n";
  Check(SUCCEEDED(registered), "real shell icon registered");
  ShowWindow(window, SW_MINIMIZE);
  Check(IsIconic(window) != FALSE, "window minimized");
  SendMessageW(window, WindowsSystemTray::kCallbackMessage, 0, MAKELPARAM(NIN_SELECT, 1)); Drain();
  Check(!IsIconic(window) && IsWindowVisible(window), "selection restores actual window");
  POINT point{}; GetCursorPos(&point);
  for (int i = 0; i < 2; ++i) {
    SendMessageW(window, WindowsSystemTray::kCallbackMessage, MAKELPARAM(point.x, point.y), MAKELPARAM(WM_CONTEXTMENU, 1));
    Drain();
    Check(IsWindow(window), "menu cancel leaves window alive");
  }
  Check(menus == 2, "real menu opens repeatedly");
  // 不重启用户 Explorer；模拟其重建消息并验证图标仍可查询。
  NOTIFYICONDATAW lost{}; lost.cbSize = sizeof(lost); lost.hWnd = window; lost.uID = 1;
  Shell_NotifyIconW(NIM_DELETE, &lost);
  Check(FAILED(Shell_NotifyIconGetRect(&id, &icon)), "simulate lost Explorer icon");
  SendMessageW(window, RegisterWindowMessageW(L"TaskbarCreated"), 0, 0);
  Check(SUCCEEDED(Shell_NotifyIconGetRect(&id, &icon)), "recovery message keeps icon available");
  SendMessageW(window, WM_CLOSE, 0, 0); Drain();
  Check(!IsWindow(window) && !tray, "normal close destroys owner");
  Check(FAILED(Shell_NotifyIconGetRect(&id, &icon)), "normal close removes shell icon");
  CloseHandle(mutex);
  HANDLE reopened = OpenMutexW(SYNCHRONIZE, FALSE, L"Local\\MissionBook.TraySmoke.SingleInstance");
  Check(reopened == nullptr, "normal host shutdown releases isolated mutex");
  if (reopened) CloseHandle(reopened);
  std::cout << "realNativeMenus=" << menus << " failures=" << failures << '\n';
  return failures == 0 ? 0 : 1;
}
