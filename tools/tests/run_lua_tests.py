#!/usr/bin/env python3
"""Run Lua tests for WFP_NavigationAssist via lupa (Lua 5.1 preferred)."""

import os
import sys


def make_lua_runtime():
    try:
        from lupa import lua51

        return lua51.LuaRuntime(unpack_returned_tuples=True)
    except ImportError:
        from lupa import LuaRuntime

        return LuaRuntime(unpack_returned_tuples=True)


def main() -> int:
    repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
    os.chdir(repo_root)

    tests = [
        os.path.join("tools", "tests", "navigation_obstacles.lua"),
        os.path.join("tools", "tests", "navigation_autorun_secure.lua"),
    ]
    for path in tests:
        lua = make_lua_runtime()
        with open(path, "r", encoding="utf-8") as f:
            src = f.read()
        print(f"Running {path} ...")
        lua.execute(src)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
