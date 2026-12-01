/* One-shot UTF-16 input for the focused WoW window in this Wine desktop. */
#define WIN32_LEAN_AND_MEAN
#define _WIN32_WINNT 0x0601
#include <windows.h>
#include <wchar.h>

static BOOL is_game_window(HWND window) {
    DWORD pid = 0;
    if (!window || !GetWindowThreadProcessId(window, &pid)) return FALSE;
    HANDLE process = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pid);
    if (!process) return FALSE;
    WCHAR name[MAX_PATH];
    DWORD len = MAX_PATH;
    BOOL found = QueryFullProcessImageNameW(process, 0, name, &len);
    CloseHandle(process);
    if (found) {
        const WCHAR *base = name;
        for (const WCHAR *p = name; *p; ++p) if (*p == L'\\' || *p == L'/') base = p + 1;
        if (!_wcsicmp(base, L"Wow-ARM64.exe")) return TRUE;
    }
    WCHAR cls[64];
    return GetClassNameW(window, cls, 64) && !_wcsicmp(cls, L"GxWindowClass");
}

static BOOL CALLBACK find_game(HWND window, LPARAM result) {
    if (!IsWindowVisible(window) || GetWindow(window, GW_OWNER) || !is_game_window(window)) return TRUE;
    *(HWND *)result = window;
    return FALSE;
}

int wmain(int argc, wchar_t **argv) {
    if (argc != 2) return 1;
    // The launcher runs WoW under wine explorer /desktop=shell. A separate wine
    // process otherwise enumerates the default desktop and can see no game at all.
    HDESK game_desktop = OpenDesktopW(L"shell", 0, FALSE, DESKTOP_READOBJECTS | DESKTOP_WRITEOBJECTS);
    if (game_desktop) SetThreadDesktop(game_desktop);
    HWND target = GetForegroundWindow();
    if (!is_game_window(target)) {
        /* The game may have no foreground window while Android shows an IME. */
        target = NULL;
        EnumWindows(find_game, (LPARAM)&target);
    }
    if (!target) return 2;
    GUITHREADINFO gui = {0};
    gui.cbSize = sizeof(gui);
    if (GetGUIThreadInfo(GetWindowThreadProcessId(target, NULL), &gui) &&
        gui.hwndFocus && (gui.hwndFocus == target || IsChild(target, gui.hwndFocus))) target = gui.hwndFocus;

    HANDLE file = CreateFileW(argv[1], GENERIC_READ, 0, NULL, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, NULL);
    if (file == INVALID_HANDLE_VALUE) return 3;
    WCHAR text[2048];
    DWORD size = GetFileSize(file, NULL), bytes = 0;
    BOOL valid = size > 0 && size != INVALID_FILE_SIZE && size % sizeof(WCHAR) == 0;
    DWORD remaining = size;
    while (valid && remaining) {
        DWORD count = remaining < sizeof(text) ? remaining : (DWORD)sizeof(text);
        valid = ReadFile(file, text, count, &bytes, NULL) && bytes == count;
        for (DWORD i = 0; valid && i < bytes / sizeof(WCHAR); ++i) {
            if (text[i] >= L' ') valid = PostMessageW(target, WM_CHAR, text[i], 1);
        }
        remaining -= count;
    }
    CloseHandle(file);
    if (!valid) return 4;
    /* Acknowledge only once every character was queued. */
    return DeleteFileW(argv[1]) ? 0 : 5;
}
