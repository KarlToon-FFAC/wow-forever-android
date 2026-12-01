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
    if (!found) return FALSE;
    const WCHAR *base = wcsrchr(name, L'\\');
    return _wcsicmp(base ? base + 1 : name, L"Wow-ARM64.exe") == 0;
}

static BOOL CALLBACK find_game(HWND window, LPARAM result) {
    if (!IsWindowVisible(window) || GetWindow(window, GW_OWNER) || !is_game_window(window)) return TRUE;
    *(HWND *)result = window;
    return FALSE;
}

int wmain(int argc, wchar_t **argv) {
    if (argc != 2) return 1;
    HWND target = GetForegroundWindow();
    if (!is_game_window(target)) {
        /* The Android input dialog can temporarily remove foreground focus. */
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
    WCHAR text[4096];
    DWORD size = GetFileSize(file, NULL), bytes = 0;
    BOOL valid = size > 0 && size <= sizeof(text) && size % sizeof(WCHAR) == 0 &&
                 ReadFile(file, text, size, &bytes, NULL) && bytes == size;
    CloseHandle(file);
    if (!valid) return 3;
    for (DWORD i = 0; i < size / sizeof(WCHAR); ++i) {
        if (text[i] < L' ') continue;
        if (!PostMessageW(target, WM_CHAR, text[i], 1)) return 4;
    }
    /* Acknowledge only once every character was queued. */
    return DeleteFileW(argv[1]) ? 0 : 5;
}
