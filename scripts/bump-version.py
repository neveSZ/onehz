#!/usr/bin/env python3
"""Bump version.properties in place and keep fastlane changelogs in sync.

Examples:
    python scripts/bump-version.py 1.3.0
    python scripts/bump-version.py --part minor
    python scripts/bump-version.py --part patch --changelog "Fixes and polish"
    python scripts/bump-version.py 1.3.5 --changelog "English notes" \\
        --changelog-locale pt-BR="Notas em português" --changelog-locale es-ES="Notas en español"

The versionCode layout is M mm (pp+1) bb, matching releases since 1.0.0:
1.2.0 -> 1020100, 1.2.1 -> 1020200, 1.3.0 -> 1030100.

The changelog text is shown in the in-app release notes, so every locale directory under
fastlane/metadata/android must receive the new <versionCode>.txt. --changelog writes en-US
only; use --changelog-locale LOCALE=TEXT for the other locales. Each text must fit in 500
characters and 500 UTF-8 bytes.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
VERSION_FILE = ROOT / "version.properties"
FASTLANE = ROOT / "fastlane" / "metadata" / "android"

SEMVER = re.compile(
    r"^(?P<major>0|[1-9]\d*)\.(?P<minor>0|[1-9]\d*)\.(?P<patch>0|[1-9]\d*)"
    r"(?:-(?P<pre>[0-9A-Za-z.-]+))?$"
)
MAX_CHANGELOG = 500


def read_version() -> tuple[str, int]:
    values: dict[str, str] = {}
    for raw in VERSION_FILE.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if line and not line.startswith("#") and "=" in line:
            key, value = (part.strip() for part in line.split("=", 1))
            values[key] = value
    return values.get("versionName", ""), int(values.get("versionCode", "0"))


def bump_part(current: str, part: str) -> str:
    match = SEMVER.match(current)
    if not match:
        raise SystemExit(f"current version {current!r} is not semantic versioning")
    major, minor, patch = (int(match.group(name)) for name in ("major", "minor", "patch"))
    if part == "major":
        return f"{major + 1}.0.0"
    if part == "minor":
        return f"{major}.{minor + 1}.0"
    return f"{major}.{minor}.{patch + 1}"


def compute_code(version: str) -> int:
    match = SEMVER.match(version)
    if not match:
        raise SystemExit(f"new version {version!r} is not semantic versioning")
    major, minor, patch = (int(match.group(name)) for name in ("major", "minor", "patch"))
    pre = match.group("pre")
    if pre is None:
        return major * 1_000_000 + minor * 10_000 + (patch + 1) * 100
    tail = re.search(r"(\d+)$", pre)
    if tail is None:
        raise SystemExit(f"prerelease {pre!r} must end with a number")
    index = int(tail.group(1))
    if not 1 <= index <= 99:
        raise SystemExit("prerelease number must be between 1 and 99")
    return major * 1_000_000 + minor * 10_000 + patch * 100 + index


def write_version(version: str, code: int) -> None:
    text = VERSION_FILE.read_text(encoding="utf-8")
    if re.search(r"^versionName=", text, flags=re.M):
        text = re.sub(r"^versionName=.*$", f"versionName={version}", text, flags=re.M)
    else:
        text = f"versionName={version}\n" + text
    if re.search(r"^versionCode=", text, flags=re.M):
        text = re.sub(r"^versionCode=.*$", f"versionCode={code}", text, flags=re.M)
    else:
        text += f"\nversionCode={code}"
    if not text.endswith("\n"):
        text += "\n"
    VERSION_FILE.write_text(text, encoding="utf-8")


def validate_changelog_text(text: str, label: str) -> None:
    if not text:
        raise SystemExit(f"changelog for {label} is empty")
    chars = len(text)
    size = len(text.encode("utf-8"))
    if chars > MAX_CHANGELOG:
        raise SystemExit(
            f"changelog for {label} is {chars} characters (max {MAX_CHANGELOG})"
        )
    if size > MAX_CHANGELOG:
        raise SystemExit(
            f"changelog for {label} is {size} UTF-8 bytes (max {MAX_CHANGELOG})"
        )


def parse_changelog_messages(
    default_text: str,
    locale_args: list[str],
    locale_dirs: list[Path],
) -> dict[str, str]:
    valid = {path.parent.name for path in locale_dirs}
    messages: dict[str, str] = {}
    if default_text:
        messages["en-US"] = default_text
    for raw in locale_args:
        if "=" not in raw:
            raise SystemExit(f"invalid --changelog-locale {raw!r}; expected LOCALE=TEXT")
        locale, text = raw.split("=", 1)
        locale = locale.strip()
        if locale not in valid:
            raise SystemExit(
                f"unknown locale {locale!r} in --changelog-locale (expected one of: "
                + ", ".join(sorted(valid))
                + ")"
            )
        if locale in messages:
            raise SystemExit(f"changelog for {locale} given more than once")
        messages[locale] = text
    for locale, text in messages.items():
        validate_changelog_text(text, locale)
    return messages


def write_changelogs(code: int, messages: dict[str, str]) -> list[Path]:
    written: list[Path] = []
    for locale in sorted(p for p in FASTLANE.glob("*/changelogs")):
        name = locale.parent.name
        target = locale / f"{code}.txt"
        if target.exists():
            print(f"keeping existing {target.relative_to(ROOT)}")
            continue
        message = messages.get(name)
        if message is None:
            continue
        target.write_text(message + "\n", encoding="utf-8")
        written.append(target)
    return written


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("version", nargs="?", help="explicit target version, e.g. 1.3.0")
    parser.add_argument("--part", choices=("major", "minor", "patch"), default=None)
    parser.add_argument("--changelog", default="", help="English changelog text for en-US")
    parser.add_argument(
        "--changelog-locale",
        action="append",
        default=[],
        metavar="LOCALE=TEXT",
        help="changelog text for a locale directory (repeatable), e.g. pt-BR=\"...\"",
    )
    parser.add_argument(
        "--dry-run", action="store_true", help="print the result without writing files"
    )
    args = parser.parse_args()

    if bool(args.version) == bool(args.part):
        parser.error("pass either a version or --part")

    current_name, current_code = read_version()
    target = args.version or bump_part(current_name, args.part or "patch")
    code = compute_code(target)

    print(f"current: {current_name} ({current_code})")
    print(f"target:  {target} ({code})")

    match = SEMVER.match(target)
    if match and match.group("pre") is None:
        print(f"tag to create: v{target}")
    if code <= current_code:
        print(
            f"ERROR: versionCode {code} is not greater than the current {current_code}",
            file=sys.stderr,
        )
        return 1

    locale_dirs = sorted(p for p in FASTLANE.glob("*/changelogs"))
    messages = parse_changelog_messages(args.changelog, args.changelog_locale, locale_dirs)
    if messages:
        missing = [
            path.parent.name
            for path in locale_dirs
            if not (path / f"{code}.txt").exists() and path.parent.name not in messages
        ]
        if missing:
            print(
                "ERROR: missing changelog text for: "
                + ", ".join(missing)
                + "; pass --changelog-locale LOCALE=TEXT for each missing locale",
                file=sys.stderr,
            )
            return 1

    if args.dry_run:
        print("dry run: no files written")
        return 0

    write_version(target, code)
    if messages:
        for path in write_changelogs(code, messages):
            print(f"wrote {path.relative_to(ROOT)}")
    print(
        "next: update docs/releases/<version>.md and the signature verification table, "
        "then run scripts/validate-version.py"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
