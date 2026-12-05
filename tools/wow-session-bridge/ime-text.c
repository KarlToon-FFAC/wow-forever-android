/* UTF-16 text into the focused WoW window on this Wine desktop.
 *
 * One-shot:  wow-ime.exe C:\path\message.utf16
 * Daemon:    wow-ime.exe --watch C:\wow-ime\inbox
 *   Polls inbox\*.req, posts WM_CHAR, deletes the request. Creates inbox\ready
 *   when the loop starts so the launcher can wait before the first commit.
 * A cold wine process per Chinese commit was ~1s; the daemon keeps the window
 * handle warm so each commit is only a file write + a few PostMessage calls.
 */
#define WIN32_LEAN_AND_MEAN
#define _WIN32_WINNT 0x0601
#include <windows.h>
#include <wchar.h>
#include <string.h>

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

static HWND resolve_target(void) {
    HDESK game_desktop = OpenDesktopW(L"shell", 0, FALSE, DESKTOP_READOBJECTS | DESKTOP_WRITEOBJECTS);
    if (game_desktop) SetThreadDesktop(game_desktop);
    HWND target = GetForegroundWindow();
    if (!is_game_window(target)) {
        target = NULL;
        EnumWindows(find_game, (LPARAM)&target);
    }
    if (!target) return NULL;
    GUITHREADINFO gui = {0};
    gui.cbSize = sizeof(gui);
    if (GetGUIThreadInfo(GetWindowThreadProcessId(target, NULL), &gui) &&
        gui.hwndFocus && (gui.hwndFocus == target || IsChild(target, gui.hwndFocus)))
        target = gui.hwndFocus;
    return target;
}

static BOOL post_file(HWND target, const WCHAR *path) {
    HANDLE file = CreateFileW(path, GENERIC_READ, 0, NULL, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, NULL);
    if (file == INVALID_HANDLE_VALUE) return FALSE;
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
    return valid;
}

static BOOL join_path(WCHAR *out, size_t cap, const WCHAR *dir, const WCHAR *name) {
    size_t ld = wcslen(dir), ln = wcslen(name);
    if (ld + 1 + ln + 1 > cap) return FALSE;
    memcpy(out, dir, ld * sizeof(WCHAR));
    out[ld] = L'\\';
    memcpy(out + ld + 1, name, (ln + 1) * sizeof(WCHAR));
    return TRUE;
}

static int oneshot(const WCHAR *path) {
    HWND target = resolve_target();
    if (!target) return 2;
    if (!post_file(target, path)) return 4;
    return DeleteFileW(path) ? 0 : 5;
}

static int watch_loop(const WCHAR *inbox) {
    CreateDirectoryW(inbox, NULL);
    WCHAR ready[MAX_PATH], quit[MAX_PATH], pattern[MAX_PATH];
    if (!join_path(ready, MAX_PATH, inbox, L"ready") ||
        !join_path(quit, MAX_PATH, inbox, L"quit") ||
        !join_path(pattern, MAX_PATH, inbox, L"*.req")) return 1;
    HANDLE ready_file = CreateFileW(ready, GENERIC_WRITE, FILE_SHARE_READ, NULL, CREATE_ALWAYS,
                                    FILE_ATTRIBUTE_NORMAL, NULL);
    if (ready_file != INVALID_HANDLE_VALUE) CloseHandle(ready_file);

    HWND target = NULL;
    HANDLE change = FindFirstChangeNotificationW(inbox, FALSE, FILE_NOTIFY_CHANGE_FILE_NAME);
    for (;;) {
        if (GetFileAttributesW(quit) != INVALID_FILE_ATTRIBUTES) {
            DeleteFileW(quit);
            DeleteFileW(ready);
            if (change != INVALID_HANDLE_VALUE) FindCloseChangeNotification(change);
            return 0;
        }
        if (!target || !IsWindow(target)) target = resolve_target();

        WIN32_FIND_DATAW found;
        HANDLE search = FindFirstFileW(pattern, &found);
        BOOL any = FALSE;
        if (search != INVALID_HANDLE_VALUE) {
            do {
                if (found.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) continue;
                WCHAR path[MAX_PATH];
                if (!join_path(path, MAX_PATH, inbox, found.cFileName)) continue;
                any = TRUE;
                if (target && post_file(target, path)) DeleteFileW(path);
            } while (FindNextFileW(search, &found));
            FindClose(search);
        }
        if (any) continue;
        if (change != INVALID_HANDLE_VALUE) {
            DWORD wait = WaitForSingleObject(change, 25);
            if (wait == WAIT_OBJECT_0) FindNextChangeNotification(change);
        } else {
            Sleep(15);
        }
    }
}

int wmain(int argc, wchar_t **argv) {
    if (argc == 3 && !wcscmp(argv[1], L"--watch")) return watch_loop(argv[2]);
    if (argc != 2) return 1;
    return oneshot(argv[1]);
}
