"""Check the proposed Android version without executing the PR's Gradle scripts."""
import os
import re
import subprocess


def version(ref):
    gradle = subprocess.check_output(
        ["git", "show", f"{ref}:app/build.gradle"], text=True
    )
    codes = re.findall(r"(?m)^[ \t]*versionCode\s+(\d+)\s*$", gradle)
    names = re.findall(r"""(?m)^[ \t]*versionName\s+['"](\d+\.\d+\.\d+)['"]\s*$""", gradle)
    if len(codes) != 1 or len(names) != 1:
        raise SystemExit(f"Expected one versionCode and one numeric x.y.z versionName in {ref}")
    return int(codes[0]), tuple(map(int, names[0].split(".")))


def check(branch, base, proposed):
    code, name = base
    if branch.startswith(("feature/", "fix/")):
        if proposed[0] > code and proposed[1] > name:
            return
        next_name = f"{name[0]}.{name[1]}.{name[2] + 1}"
        raise SystemExit(
            f"Increase both values in app/build.gradle, e.g. versionCode {code + 1} "
            f"and versionName '{next_name}'."
        )
    if branch.startswith(("techdebt/", "refactor/", "refactoring/")) and proposed != base:
        raise SystemExit("Keep versionCode and versionName unchanged for technical debt and refactoring.")


if __name__ == "__main__":
    check(os.environ["GITHUB_HEAD_REF"], version(os.environ["BASE_SHA"]), version("HEAD"))
