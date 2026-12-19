#!/usr/bin/env python3
"""Maintain translation status manifests and generated translation docs.

The script intentionally has no third-party dependencies: it only uses the
standard library so it can run both locally and in GitHub Actions.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app" / "src" / "main" / "res"
STATUS_DIR = ROOT / "translations" / "status"
DOCS_FILE = ROOT / "docs" / "TRANSLATIONS.md"
DOCS_START = "<!-- translations-status:start -->"
DOCS_END = "<!-- translations-status:end -->"
DOCS_GLOSSARY_START = "<!-- translations-glossary:start -->"
DOCS_GLOSSARY_END = "<!-- translations-glossary:end -->"
GLOSSARY_DIR = ROOT / "translations" / "glossary"
TERMS_FILE = GLOSSARY_DIR / "terms.tsv"
KEEP_FILE = GLOSSARY_DIR / "keep.txt"
IDENTICAL_FILE = GLOSSARY_DIR / "identical.tsv"
LENGTH_FILE = GLOSSARY_DIR / "length.tsv"
TERMS_COLUMNS = ("en", *("pt-BR", "es", "de", "ru", "zh-CN", "id"), "notes")
ENGLISH_STOPWORDS = (
    "the", "and", "with", "your", "you", "must", "should", "this", "that",
    "when", "while", "from", "into", "does", "not", "are", "of", "for",
)

SOURCE_LOCALE = "en"
TARGET_LOCALES = ("pt-BR", "es", "de", "ru", "zh-CN", "id")
ALL_LOCALES = (SOURCE_LOCALE, *TARGET_LOCALES)

LOCALE_DIRS = {
    "en": "values",
    "pt-BR": "values-pt-rBR",
    "es": "values-es",
    "de": "values-de",
    "ru": "values-ru",
    "zh-CN": "values-zh-rCN",
    "id": "values-in",
}
LOCALE_NAMES = {
    "pt-BR": "Português (Brasil)",
    "es": "Español",
    "de": "Deutsch",
    "ru": "Русский",
    "zh-CN": "简体中文",
    "id": "Bahasa Indonesia",
}
LOCALE_ALIASES = {
    "en": "en",
    "pt-br": "pt-BR",
    "pt-rbr": "pt-BR",
    "pt_br": "pt-BR",
    "es": "es",
    "de": "de",
    "ru": "ru",
    "zh-cn": "zh-CN",
    "zh-rcn": "zh-CN",
    "zh_cn": "zh-CN",
    "id": "id",
    "in": "id",
}
PLURAL_QUANTITIES = {
    "en": ("one", "other"),
    "pt-BR": ("one", "many", "other"),
    "es": ("one", "many", "other"),
    "de": ("one", "other"),
    "ru": ("one", "few", "many", "other"),
    "zh-CN": ("other",),
    "id": ("other",),
}
ORIGINS = ("ai", "human")
ENTRY_FIELDS = ("origin", "reviewed_by", "source_sha256", "target_sha256")
HANDLE_RE = re.compile(r"^[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?$")
SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
FORMAT_RE = re.compile(r"%(?:(\d+)\$)?([-+ #0,]*)(\d+)?(?:\.(\d+))?([A-Za-z%])")


@dataclass
class Resource:
    kind: str
    value: Any
    file: str
    translatable: bool = True


@dataclass
class Glossary:
    terms: list[dict[str, str]] = field(default_factory=list)
    keep_terms: list[str] = field(default_factory=list)
    identical: dict[tuple[str, str], str] = field(default_factory=dict)
    lengths: dict[tuple[str, str], str] = field(default_factory=dict)


@dataclass
class Analysis:
    errors: list[str] = field(default_factory=list)
    warnings: list[str] = field(default_factory=list)
    base: dict[str, Resource] = field(default_factory=dict)
    locales: dict[str, dict[str, Resource]] = field(default_factory=dict)
    manifests: dict[str, dict[str, dict[str, Any]]] = field(default_factory=dict)
    stats: dict[str, dict[str, int]] = field(default_factory=dict)
    identical: dict[str, list[str]] = field(default_factory=dict)
    outdated_keys: dict[str, list[str]] = field(default_factory=dict)
    glossary: Glossary = field(default_factory=Glossary)


@dataclass
class AuditFinding:
    locale: str
    check: str
    key: str
    detail: str


def configure_output() -> None:
    for stream in (sys.stdout, sys.stderr):
        reconfigure = getattr(stream, "reconfigure", None)
        if reconfigure is not None:
            try:
                reconfigure(encoding="utf-8", errors="backslashreplace")
            except (ValueError, OSError):
                pass


def display_path(path: Path) -> str:
    return str(path.relative_to(ROOT)).replace("\\", "/")


def write_text(path: Path, text: str) -> None:
    with path.open("w", encoding="utf-8", newline="\n") as handle:
        handle.write(text)


def normalize_locale(value: str) -> str | None:
    return LOCALE_ALIASES.get(value.strip().lower())


def valid_handle(value: str) -> bool:
    return HANDLE_RE.fullmatch(value) is not None


def load_locale(locale: str, errors: list[str]) -> dict[str, Resource]:
    resources: dict[str, Resource] = {}
    folder = RES / LOCALE_DIRS[locale]
    files = sorted(folder.glob("strings*.xml"))
    if not files:
        errors.append(f"{locale}: no strings*.xml files in {LOCALE_DIRS[locale]}")
        return resources

    for path in files:
        try:
            root = ET.parse(path).getroot()
        except ET.ParseError as exc:
            errors.append(f"{locale}: invalid XML in {path.name}: {exc}")
            continue
        if root.tag != "resources":
            errors.append(f"{locale}: {path.name} root is <{root.tag}>, expected <resources>")
            continue

        for element in root:
            if element.tag not in ("string", "plurals"):
                continue
            name = element.attrib.get("name")
            if not name:
                errors.append(f"{locale}: {path.name} has <{element.tag}> without a name")
                continue
            if name in resources:
                errors.append(f"{locale}: duplicate key '{name}' in {path.name}")
                continue
            translatable = element.attrib.get("translatable", "true").lower() != "false"
            if element.tag == "string":
                resources[name] = Resource(
                    "string", "".join(element.itertext()), path.name, translatable
                )
                continue

            items: dict[str, str] = {}
            for item in element.findall("item"):
                quantity = item.attrib.get("quantity")
                if not quantity:
                    errors.append(f"{locale}: plurals '{name}' has an <item> without quantity")
                    continue
                if quantity in items:
                    errors.append(
                        f"{locale}: plurals '{name}' has duplicate quantity '{quantity}'"
                    )
                    continue
                items[quantity] = "".join(item.itertext())
            if not items:
                errors.append(f"{locale}: plurals '{name}' has no items")
            resources[name] = Resource("plurals", items, path.name, translatable)

    return resources


def digest(resource: Resource) -> str:
    if resource.kind == "string":
        payload = str(resource.value)
    else:
        payload = "\n".join(
            f"{quantity}={resource.value[quantity]}" for quantity in sorted(resource.value)
        )
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()


def format_signature(text: str) -> tuple[tuple[tuple[str, str, str, str, str], ...], int] | None:
    specs: list[tuple[str, str, str, str, str]] = []
    percents = 0
    position = 0
    for match in FORMAT_RE.finditer(text):
        if "%" in text[position:match.start()]:
            return None
        position = match.end()
        index, flags, width, precision, conversion = match.groups()
        if conversion == "%":
            if index is not None or flags or width or precision:
                return None
            percents += 1
            continue
        specs.append(
            (index or "", flags or "", width or "", precision or "", conversion)
        )
    if "%" in text[position:]:
        return None
    specs.sort()
    return tuple(specs), percents


def check_placeholders(locale: str, key: str, base: Resource, target: Resource, errors: list[str]) -> None:
    if base.kind != target.kind:
        errors.append(
            f"{locale}: '{key}' is <{target.kind}> but English is <{base.kind}>"
        )
        return

    if base.kind == "string":
        expected = format_signature(base.value)
        if expected is None:
            errors.append(f"en: '{key}' has an invalid format placeholder")
            return
        actual = format_signature(target.value)
        if actual is None:
            errors.append(f"{locale}: '{key}' has an invalid format placeholder")
            return
        if actual != expected:
            errors.append(
                f"{locale}: '{key}' placeholders differ from English "
                f"({format_debug(actual)} vs {format_debug(expected)})"
            )
        return

    for quantity, text in sorted(target.value.items()):
        base_text = base.value.get(quantity, base.value.get("other"))
        if base_text is None:
            continue
        expected = format_signature(base_text)
        if expected is None:
            errors.append(f"en: '{key}' ({quantity}) has an invalid format placeholder")
            continue
        actual = format_signature(text)
        if actual is None:
            errors.append(f"{locale}: '{key}' ({quantity}) has an invalid format placeholder")
            continue
        if actual != expected:
            errors.append(
                f"{locale}: '{key}' ({quantity}) placeholders differ from English "
                f"({format_debug(actual)} vs {format_debug(expected)})"
            )


def format_debug(signature: tuple[tuple[tuple[str, str, str, str, str], ...], int]) -> str:
    specs, percents = signature
    rendered = []
    for index, flags, width, precision, conversion in specs:
        spec = "%" + (f"{index}$" if index else "") + flags + width
        if precision:
            spec += f".{precision}"
        rendered.append(spec + conversion)
    if percents:
        rendered.append("%%" * percents)
    return "".join(rendered) or "(none)"


def check_plural_quantities(locale: str, key: str, resource: Resource, errors: list[str]) -> None:
    expected = set(PLURAL_QUANTITIES[locale])
    actual = set(resource.value)
    if actual != expected:
        errors.append(
            f"{locale}: plurals '{key}' has quantities {sorted(actual)}; "
            f"expected {sorted(expected)}"
        )


def load_manifest(locale: str, errors: list[str]) -> dict[str, dict[str, Any]] | None:
    path = STATUS_DIR / f"{locale}.json"
    if not path.is_file():
        errors.append(f"{locale}: missing manifest {display_path(path)}")
        return None
    try:
        raw = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        errors.append(f"{locale}: invalid manifest {path.name}: {exc}")
        return None
    if not isinstance(raw, dict):
        errors.append(f"{locale}: manifest root must be an object")
        return None
    if set(raw) != {"locale", "entries"}:
        errors.append(f"{locale}: manifest must contain exactly 'locale' and 'entries'")
    if raw.get("locale") != locale:
        errors.append(
            f"{locale}: manifest locale is {raw.get('locale')!r}, expected {locale!r}"
        )
    entries = raw.get("entries")
    if not isinstance(entries, dict):
        errors.append(f"{locale}: manifest 'entries' must be an object")
        return None

    clean: dict[str, dict[str, Any]] = {}
    for key, entry in entries.items():
        if not isinstance(entry, dict):
            errors.append(f"{locale}: manifest entry '{key}' must be an object")
            continue
        if set(entry) != set(ENTRY_FIELDS):
            errors.append(
                f"{locale}: manifest entry '{key}' must contain exactly "
                f"{', '.join(ENTRY_FIELDS)}"
            )
            continue
        origin = entry["origin"]
        reviewed_by = entry["reviewed_by"]
        source_sha = entry["source_sha256"]
        target_sha = entry["target_sha256"]
        valid = True
        if origin not in ORIGINS:
            errors.append(
                f"{locale}: manifest entry '{key}' has invalid origin {origin!r}"
            )
            valid = False
        if reviewed_by is not None and (
            not isinstance(reviewed_by, str) or not valid_handle(reviewed_by)
        ):
            errors.append(
                f"{locale}: manifest entry '{key}' has invalid reviewed_by "
                f"{reviewed_by!r} (expected a GitHub handle or null)"
            )
            valid = False
        for field_name, value in (
            ("source_sha256", source_sha),
            ("target_sha256", target_sha),
        ):
            if not isinstance(value, str) or SHA256_RE.fullmatch(value) is None:
                errors.append(
                    f"{locale}: manifest entry '{key}' has invalid {field_name}"
                )
                valid = False
        if valid:
            clean[key] = {
                "origin": origin,
                "reviewed_by": reviewed_by,
                "source_sha256": source_sha,
                "target_sha256": target_sha,
            }
    return clean


def write_manifest(locale: str, entries: dict[str, dict[str, Any]]) -> None:
    payload = {
        "locale": locale,
        "entries": {key: entries[key] for key in sorted(entries)},
    }
    text = json.dumps(payload, indent=2, ensure_ascii=False) + "\n"
    STATUS_DIR.mkdir(parents=True, exist_ok=True)
    write_text(STATUS_DIR / f"{locale}.json", text)


def read_tsv_rows(
    path: Path, expected_header: list[str], errors: list[str]
) -> list[list[str]] | None:
    if not path.is_file():
        errors.append(f"missing glossary file {display_path(path)}")
        return None
    rows: list[list[str]] = []
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), start=1):
        if number == 1:
            header = line.split("\t")
            if header != expected_header:
                errors.append(
                    f"{display_path(path)}: header must be {expected_header}, got {header}"
                )
                return None
            continue
        if not line.strip():
            continue
        cells = line.split("\t")
        if len(cells) != len(expected_header):
            errors.append(
                f"{display_path(path)}:{number}: expected {len(expected_header)} "
                f"tab-separated columns, got {len(cells)}"
            )
            continue
        rows.append(cells)
    return rows


def load_pair_table(
    path: Path, errors: list[str]
) -> dict[tuple[str, str], str]:
    rows = read_tsv_rows(path, ["locale", "key", "reason"], errors)
    entries: dict[tuple[str, str], str] = {}
    if rows is None:
        return entries
    for locale, key, reason in rows:
        if locale not in TARGET_LOCALES:
            errors.append(
                f"{display_path(path)}: unknown locale {locale!r} (expected one of: "
                + ", ".join(TARGET_LOCALES)
                + ")"
            )
            continue
        if not key.strip() or not reason.strip():
            errors.append(
                f"{display_path(path)}: entry for {locale} needs a key and a reason"
            )
            continue
        pair = (locale, key.strip())
        if pair in entries:
            errors.append(
                f"{display_path(path)}: duplicate entry for {locale} '{key}'"
            )
            continue
        entries[pair] = reason.strip()
    return entries


def load_glossary(errors: list[str]) -> Glossary:
    glossary = Glossary()

    rows = read_tsv_rows(TERMS_FILE, list(TERMS_COLUMNS), errors)
    if rows is not None:
        seen: set[str] = set()
        for cells in rows:
            term = dict(zip(TERMS_COLUMNS, cells))
            english = term["en"].strip()
            if not english:
                errors.append(f"{display_path(TERMS_FILE)}: empty English term")
                continue
            if english in seen:
                errors.append(
                    f"{display_path(TERMS_FILE)}: duplicate term {english!r}"
                )
                continue
            seen.add(english)
            missing = [column for column in TERMS_COLUMNS[:-1] if not term[column].strip()]
            if missing:
                errors.append(
                    f"{display_path(TERMS_FILE)}: term {english!r} is missing "
                    + ", ".join(missing)
                )
                continue
            for column in TERMS_COLUMNS:
                term[column] = term[column].strip()
            glossary.terms.append(term)
        if not glossary.terms:
            errors.append(f"{display_path(TERMS_FILE)}: no terms defined")

    if not KEEP_FILE.is_file():
        errors.append(f"missing glossary file {display_path(KEEP_FILE)}")
    else:
        seen_terms: set[str] = set()
        for line in KEEP_FILE.read_text(encoding="utf-8").splitlines():
            value = line.strip()
            if not value or value.startswith("#"):
                continue
            if value in seen_terms:
                errors.append(
                    f"{display_path(KEEP_FILE)}: duplicate term {value!r}"
                )
                continue
            seen_terms.add(value)
            glossary.keep_terms.append(value)
        if not glossary.keep_terms:
            errors.append(f"{display_path(KEEP_FILE)}: no terms defined")

    glossary.identical = load_pair_table(IDENTICAL_FILE, errors)
    glossary.lengths = load_pair_table(LENGTH_FILE, errors)
    return glossary


def validate_glossary_keys(analysis: Analysis) -> None:
    glossary = analysis.glossary
    for label, table in (
        ("identical.tsv", glossary.identical),
        ("length.tsv", glossary.lengths),
    ):
        for locale, key in table:
            base = analysis.base.get(key)
            path = IDENTICAL_FILE if label == "identical.tsv" else LENGTH_FILE
            if base is None:
                analysis.errors.append(
                    f"{display_path(path)}: {locale} references unknown key '{key}'"
                )
            elif not base.translatable:
                analysis.errors.append(
                    f"{display_path(path)}: {locale} references untranslatable key '{key}'"
                )


def analyze() -> Analysis:
    analysis = Analysis()
    errors = analysis.errors

    analysis.base = load_locale(SOURCE_LOCALE, errors)
    if not analysis.base:
        errors.append("en: no base strings loaded")
    analysis.glossary = load_glossary(errors)
    validate_glossary_keys(analysis)
    for key in sorted(analysis.base):
        resource = analysis.base[key]
        if resource.kind == "plurals":
            check_plural_quantities(SOURCE_LOCALE, key, resource, errors)
        else:
            for text in [resource.value]:
                if format_signature(text) is None:
                    errors.append(f"en: '{key}' has an invalid format placeholder")

    if STATUS_DIR.is_dir():
        expected_files = {f"{locale}.json" for locale in TARGET_LOCALES}
        for path in sorted(STATUS_DIR.glob("*.json")):
            if path.name not in expected_files:
                errors.append(f"unexpected manifest file {display_path(path)}")
    else:
        errors.append(f"missing manifest directory {display_path(STATUS_DIR)}")

    for locale in TARGET_LOCALES:
        locale_resources = load_locale(locale, errors)
        analysis.locales[locale] = locale_resources
        analysis.identical[locale] = []
        analysis.outdated_keys[locale] = []

        for key in sorted(locale_resources):
            target = locale_resources[key]
            base = analysis.base.get(key)
            if base is None:
                errors.append(f"{locale}: extra key '{key}' is not in English")
                continue
            if not base.translatable:
                errors.append(
                    f"{locale}: untranslatable key '{key}' must not be copied into the locale"
                )
                continue
            if target.kind == "plurals":
                check_plural_quantities(locale, key, target, errors)
            check_placeholders(locale, key, base, target, errors)

        manifest = load_manifest(locale, errors)
        analysis.manifests[locale] = manifest or {}

        stats = {
            "total": sum(1 for resource in analysis.base.values() if resource.translatable),
            "reviewed": 0,
            "human_pending": 0,
            "ai_pending": 0,
            "outdated": 0,
            "untranslated": 0,
        }
        analysis.stats[locale] = stats

        tracked = {
            key
            for key, resource in analysis.base.items()
            if resource.translatable and key in locale_resources
        }
        stats["untranslated"] = stats["total"] - len(tracked)

        if manifest is not None:
            for key in sorted(tracked):
                entry = manifest.get(key)
                if entry is None:
                    errors.append(f"{locale}: manifest missing entry for '{key}'")
                    continue
                base = analysis.base[key]
                target = locale_resources[key]
                source_sha = digest(base)
                target_sha = digest(target)
                if entry["target_sha256"] != target_sha:
                    errors.append(
                        f"{locale}: manifest target_sha256 does not match '{key}' "
                        f"(run: python scripts/translations.py set {locale} {key} "
                        "--origin ai|human, or sync)"
                    )
                    continue
                if entry["source_sha256"] != source_sha:
                    stats["outdated"] += 1
                    analysis.outdated_keys[locale].append(key)
                    analysis.warnings.append(
                        f"{locale}: '{key}' is outdated (English changed after translation)"
                    )
                    continue
                if entry["reviewed_by"] is not None:
                    stats["reviewed"] += 1
                elif entry["origin"] == "human":
                    stats["human_pending"] += 1
                else:
                    stats["ai_pending"] += 1
                if (
                    base.kind == "string"
                    and target.kind == "string"
                    and base.value == target.value
                ):
                    analysis.identical[locale].append(key)

            for key in sorted(manifest):
                if key in tracked:
                    continue
                base = analysis.base.get(key)
                if base is None:
                    errors.append(
                        f"{locale}: manifest has entry for '{key}' which is not in English"
                    )
                elif not base.translatable:
                    errors.append(
                        f"{locale}: manifest must not track untranslatable key '{key}'"
                    )
                else:
                    errors.append(
                        f"{locale}: manifest has entry for '{key}' which is not in the locale XML"
                    )

    return analysis


def reviewed_percent(stats: dict[str, int]) -> int:
    if stats["total"] == 0:
        return 0
    return round(100 * stats["reviewed"] / stats["total"])


def render_status_table(analysis: Analysis) -> str:
    rows = [
        "| Locale | Language | Strings | Reviewed | Human pending | AI pending | "
        "Outdated | Untranslated | Reviewed % |",
        "|---|---|---:|---:|---:|---:|---:|---:|---:|",
    ]
    for locale in TARGET_LOCALES:
        stats = analysis.stats[locale]
        rows.append(
            f"| `{locale}` | {LOCALE_NAMES[locale]} | {stats['total']} | "
            f"{stats['reviewed']} | {stats['human_pending']} | {stats['ai_pending']} | "
            f"{stats['outdated']} | {stats['untranslated']} | "
            f"{reviewed_percent(stats)}% |"
        )
    return "\n".join(rows)


def render_where_to_help(analysis: Analysis) -> str:
    ranked = []
    for index, locale in enumerate(TARGET_LOCALES):
        stats = analysis.stats[locale]
        pending = stats["total"] - stats["reviewed"]
        if pending <= 0:
            continue
        ranked.append(
            (
                stats["reviewed"] / stats["total"] if stats["total"] else 0,
                -pending,
                index,
                locale,
                pending,
                stats["reviewed"],
                stats["total"],
            )
        )
    if not ranked:
        return "**Where to help:** every translatable string is reviewed in every locale."
    ranked.sort()
    parts = [
        f"{LOCALE_NAMES[locale]} (`{locale}`) — {pending} pending "
        f"({reviewed}/{total} reviewed)"
        for _, _, _, locale, pending, reviewed, total in ranked
    ]
    return "**Where to help:** " + "; ".join(parts) + "."


def render_docs_block(analysis: Analysis) -> str:
    return "\n".join(
        [
            DOCS_START,
            render_status_table(analysis),
            "",
            render_where_to_help(analysis),
            DOCS_END,
        ]
    )


def render_glossary_table(glossary: Glossary) -> str:
    header = "| en | " + " | ".join(TARGET_LOCALES) + " |"
    separator = "|" + "---|" * (1 + len(TARGET_LOCALES))
    rows = [header, separator]
    for term in glossary.terms:
        cells = [term["en"], *(term[locale] for locale in TARGET_LOCALES)]
        rows.append("| " + " | ".join(cell.replace("|", "\\|") for cell in cells) + " |")
    return "\n".join(rows)


def render_glossary_block(glossary: Glossary) -> str:
    return "\n".join(
        [
            DOCS_GLOSSARY_START,
            render_glossary_table(glossary),
            DOCS_GLOSSARY_END,
        ]
    )


def iter_text_pairs(
    analysis: Analysis, locale: str, key: str
) -> list[tuple[str, str]]:
    base = analysis.base[key]
    target = analysis.locales[locale][key]
    if base.kind == "string":
        return [(base.value, target.value)]
    pairs: list[tuple[str, str]] = []
    for quantity in sorted(target.value):
        base_text = base.value.get(quantity, base.value.get("other"))
        if base_text is not None:
            pairs.append((base_text, target.value[quantity]))
    return pairs


def collect_audit(analysis: Analysis, locales: list[str]) -> list[AuditFinding]:
    findings: list[AuditFinding] = []
    glossary = analysis.glossary
    stopwords = frozenset(ENGLISH_STOPWORDS)
    for locale in locales:
        resources = analysis.locales.get(locale, {})
        listed_identical = {
            key for (entry_locale, key) in glossary.identical if entry_locale == locale
        }
        for key in analysis.identical.get(locale, []):
            if key not in listed_identical:
                findings.append(
                    AuditFinding(
                        locale,
                        "identical",
                        key,
                        "equals English and is not listed in translations/glossary/identical.tsv",
                    )
                )
        for key in sorted(listed_identical):
            if key not in analysis.identical.get(locale, []):
                findings.append(
                    AuditFinding(
                        locale,
                        "identical-stale",
                        key,
                        "listed in identical.tsv but no longer identical to English",
                    )
                )
        for key in sorted(resources):
            base = analysis.base.get(key)
            target = resources[key]
            if base is None or not base.translatable or base.kind != target.kind:
                continue
            pairs = iter_text_pairs(analysis, locale, key)
            if base.kind == "string":
                en_length = len(base.value.strip())
                target_length = len(target.value.strip())
                if (
                    4 <= en_length <= 12
                    and " " not in base.value.strip()
                    and target_length > max(16, en_length * 2)
                    and (locale, key) not in glossary.lengths
                ):
                    findings.append(
                        AuditFinding(
                            locale,
                            "length",
                            key,
                            f"{target_length} chars vs {en_length} in English",
                        )
                    )
            missing_terms = [
                term
                for term in glossary.keep_terms
                if any(term in source and term not in translated for source, translated in pairs)
            ]
            if missing_terms:
                findings.append(
                    AuditFinding(
                        locale,
                        "keep-term",
                        key,
                        "missing " + ", ".join(missing_terms),
                    )
                )
            if base.kind == "string" and target.value.strip() != base.value.strip():
                words = sorted(
                    {
                        word.lower()
                        for word in re.findall(r"\b[A-Za-z]+\b", target.value)
                    }
                    & stopwords
                )
                if len(words) >= 2:
                    findings.append(
                        AuditFinding(
                            locale,
                            "english",
                            key,
                            "possible English left: " + ", ".join(words),
                        )
                    )
    return findings


def render_quality_triage(analysis: Analysis) -> str:
    findings = collect_audit(analysis, list(TARGET_LOCALES))
    order = ("length", "keep-term", "identical", "identical-stale", "english")
    lines = ["Quality triage (advisory; run `python scripts/translations.py audit`):"]
    for locale in TARGET_LOCALES:
        counts: dict[str, int] = {}
        for finding in findings:
            if finding.locale == locale:
                counts[finding.check] = counts.get(finding.check, 0) + 1
        rendered = ", ".join(
            f"{counts[check]} {check}" for check in order if counts.get(check)
        )
        lines.append(f"- {locale}: {rendered or 'none'}")
    return "\n".join(lines)


def print_errors(errors: list[str]) -> None:
    for error in errors:
        print(f"ERROR: {error}")


def run_check() -> int:
    analysis = analyze()
    for warning in analysis.warnings:
        print(f"WARNING: {warning}")
    print_errors(analysis.errors)
    if analysis.errors:
        print(
            f"FAILED: {len(analysis.errors)} error(s), "
            f"{len(analysis.warnings)} warning(s)"
        )
        return 1
    total = analysis.stats[TARGET_LOCALES[0]]["total"]
    print(
        f"OK: {len(TARGET_LOCALES)} locale(s), {total} translatable strings, "
        f"0 errors, {len(analysis.warnings)} warning(s)"
    )
    return 0


def run_report() -> int:
    analysis = analyze()
    if analysis.errors:
        print_errors(analysis.errors)
        print(f"FAILED: {len(analysis.errors)} error(s)")
        return 1
    print("Translation status")
    print()
    print(render_status_table(analysis))
    print()
    print(render_where_to_help(analysis))
    print()
    print("Strings identical to English (triage: intentional terms or missing translation):")
    for locale in TARGET_LOCALES:
        keys = analysis.identical[locale]
        rendered = ", ".join(f"`{key}`" for key in keys) if keys else "none"
        print(f"- {locale} ({len(keys)}): {rendered}")
    if any(analysis.outdated_keys.values()):
        print()
        print("Outdated translations (English changed after the manifest hash):")
        for locale in TARGET_LOCALES:
            keys = analysis.outdated_keys[locale]
            if not keys:
                continue
            rendered = ", ".join(f"`{key}`" for key in keys)
            print(f"- {locale} ({len(keys)}): {rendered}")
    print()
    print(render_quality_triage(analysis))
    return 0


def run_audit(locale_args: list[str]) -> int:
    analysis = analyze()
    if analysis.errors:
        print_errors(analysis.errors)
        print(f"FAILED: {len(analysis.errors)} error(s)")
        return 1
    errors: list[str] = []
    locales = resolve_target_locales(locale_args, errors)
    if errors:
        print_errors(errors)
        return 1
    findings = collect_audit(analysis, locales)
    print("Translation quality audit (advisory; findings do not fail the build)")
    print()
    if not findings:
        print("No findings.")
        return 0
    for locale in locales:
        items = [finding for finding in findings if finding.locale == locale]
        if not items:
            continue
        print(f"- {locale} ({len(items)} finding(s))")
        for finding in items:
            print(f"  [{finding.check}] {finding.key}: {finding.detail}")
    counts: dict[str, int] = {}
    for finding in findings:
        counts[finding.check] = counts.get(finding.check, 0) + 1
    print()
    print(
        "Summary: "
        + ", ".join(f"{check}={count}" for check, count in sorted(counts.items()))
    )
    return 0


def replace_docs_block(
    text: str, start_marker: str, end_marker: str, content: str
) -> tuple[str | None, str | None]:
    start = text.find(start_marker)
    end = text.find(end_marker)
    if (
        start == -1
        or end == -1
        or end < start
        or text.count(start_marker) != 1
        or text.count(end_marker) != 1
    ):
        return None, (
            f"{display_path(DOCS_FILE)} must contain {start_marker} and "
            f"{end_marker} exactly once"
        )
    return text[:start] + content + text[end + len(end_marker):], None


def run_write_docs(check: bool) -> int:
    analysis = analyze()
    if analysis.errors:
        print_errors(analysis.errors)
        print(f"FAILED: {len(analysis.errors)} error(s)")
        return 1
    if not DOCS_FILE.is_file():
        print(f"ERROR: missing {display_path(DOCS_FILE)}")
        return 1
    original = DOCS_FILE.read_text(encoding="utf-8")
    updated, error = replace_docs_block(
        original, DOCS_START, DOCS_END, render_docs_block(analysis)
    )
    if error is not None:
        print(f"ERROR: {error}")
        return 1
    updated, error = replace_docs_block(
        updated,
        DOCS_GLOSSARY_START,
        DOCS_GLOSSARY_END,
        render_glossary_block(analysis.glossary),
    )
    if error is not None:
        print(f"ERROR: {error}")
        return 1
    if updated == original:
        print(f"OK: {display_path(DOCS_FILE)} is up to date")
        return 0
    if check:
        print(
            f"ERROR: {display_path(DOCS_FILE)} is out of date; run: "
            "python scripts/translations.py write-docs"
        )
        return 1
    write_text(DOCS_FILE, updated)
    print(f"Updated {display_path(DOCS_FILE)}")
    return 0


def resolve_target_locales(values: list[str], errors: list[str]) -> list[str]:
    if not values:
        return list(TARGET_LOCALES)
    resolved: list[str] = []
    for value in values:
        locale = normalize_locale(value)
        if locale is None:
            errors.append(
                f"unknown locale {value!r} (expected one of: "
                + ", ".join(TARGET_LOCALES)
                + ")"
            )
        elif locale == SOURCE_LOCALE:
            errors.append("English is the source locale and has no manifest")
        elif locale not in resolved:
            resolved.append(locale)
    return resolved


def run_set(
    locale_arg: str,
    key: str,
    origin: str,
    reviewed_by: str | None,
    clear_review: bool,
) -> int:
    errors: list[str] = []
    locale = normalize_locale(locale_arg)
    if locale is None:
        print(f"ERROR: unknown locale {locale_arg!r}")
        return 1
    if locale == SOURCE_LOCALE:
        print("ERROR: English is the source locale and has no manifest")
        return 1
    if reviewed_by is not None and not valid_handle(reviewed_by):
        print(
            f"ERROR: invalid GitHub handle {reviewed_by!r} for --reviewed-by"
        )
        return 1

    base = load_locale(SOURCE_LOCALE, errors)
    locale_resources = load_locale(locale, errors)
    manifest = load_manifest(locale, errors)
    if errors or manifest is None:
        print_errors(errors)
        return 1
    base_resource = base.get(key)
    if base_resource is None:
        print(f"ERROR: key '{key}' is not in English")
        return 1
    if not base_resource.translatable:
        print(f"ERROR: key '{key}' is marked translatable=\"false\" in English")
        return 1
    target = locale_resources.get(key)
    if target is None:
        print(
            f"ERROR: key '{key}' is not present in {LOCALE_DIRS[locale]}; "
            "add the translation to the XML first"
        )
        return 1
    if target.kind != base_resource.kind:
        print(
            f"ERROR: key '{key}' is <{target.kind}> in {locale} but "
            f"<{base_resource.kind}> in English"
        )
        return 1

    source_sha = digest(base_resource)
    target_sha = digest(target)
    previous = manifest.get(key)
    if clear_review:
        reviewer = None
    elif reviewed_by is not None:
        reviewer = reviewed_by
    elif previous is None:
        reviewer = None
    else:
        hashes_changed = (
            previous["source_sha256"] != source_sha
            or previous["target_sha256"] != target_sha
        )
        reviewer = None if hashes_changed else previous["reviewed_by"]

    entries = dict(manifest)
    entries[key] = {
        "origin": origin,
        "reviewed_by": reviewer,
        "source_sha256": source_sha,
        "target_sha256": target_sha,
    }
    write_manifest(locale, entries)
    reviewer_label = reviewer if reviewer is not None else "none"
    print(
        f"{locale}: {key} -> origin={origin}, reviewed_by={reviewer_label}"
    )
    return 0


def run_sync(
    locale_args: list[str],
    origin: str,
    reviewed_by: str | None,
) -> int:
    errors: list[str] = []
    if reviewed_by is not None and not valid_handle(reviewed_by):
        print(f"ERROR: invalid GitHub handle {reviewed_by!r} for --reviewed-by")
        return 1
    locales = resolve_target_locales(locale_args, errors)
    base = load_locale(SOURCE_LOCALE, errors)
    if errors:
        print_errors(errors)
        return 1

    for locale in locales:
        locale_errors: list[str] = []
        locale_resources = load_locale(locale, locale_errors)
        manifest = load_manifest(locale, locale_errors)
        if locale_errors or manifest is None:
            print_errors(locale_errors)
            return 1
        tracked = {
            key
            for key, resource in base.items()
            if resource.translatable and key in locale_resources
        }
        entries: dict[str, dict[str, Any]] = {}
        added: list[str] = []
        refreshed: list[str] = []
        cleared: list[str] = []
        for key in sorted(tracked):
            source_sha = digest(base[key])
            target_sha = digest(locale_resources[key])
            previous = manifest.get(key)
            if previous is None:
                entries[key] = {
                    "origin": origin,
                    "reviewed_by": reviewed_by,
                    "source_sha256": source_sha,
                    "target_sha256": target_sha,
                }
                added.append(key)
                continue
            entry = dict(previous)
            if (
                entry["source_sha256"] != source_sha
                or entry["target_sha256"] != target_sha
            ):
                entry["source_sha256"] = source_sha
                entry["target_sha256"] = target_sha
                if entry["reviewed_by"] is not None:
                    entry["reviewed_by"] = None
                    cleared.append(key)
                refreshed.append(key)
            entries[key] = entry
        removed = sorted(key for key in manifest if key not in entries)
        changed = entries != manifest or removed
        if changed:
            write_manifest(locale, entries)
        print(
            f"{locale}: +{len(added)} new, ~{len(refreshed)} refreshed, "
            f"-{len(removed)} removed"
        )
        if cleared:
            print(f"  review cleared (hashes changed): {', '.join(cleared)}")
        if added:
            print(f"  added: {', '.join(added)}")
        if removed:
            print(f"  removed: {', '.join(removed)}")
        if not changed:
            print("  no changes")
    return 0


def run_prune(locale_args: list[str]) -> int:
    errors: list[str] = []
    locales = resolve_target_locales(locale_args, errors)
    base = load_locale(SOURCE_LOCALE, errors)
    if errors:
        print_errors(errors)
        return 1
    for locale in locales:
        locale_errors: list[str] = []
        locale_resources = load_locale(locale, locale_errors)
        manifest = load_manifest(locale, locale_errors)
        if locale_errors or manifest is None:
            print_errors(locale_errors)
            return 1
        tracked = {
            key
            for key, resource in base.items()
            if resource.translatable and key in locale_resources
        }
        kept = {key: entry for key, entry in manifest.items() if key in tracked}
        removed = sorted(key for key in manifest if key not in kept)
        if removed:
            write_manifest(locale, kept)
        print(f"{locale}: removed {len(removed)} stale entry/entries")
        if removed:
            print(f"  removed: {', '.join(removed)}")
    return 0


def run_init(
    locale_args: list[str],
    origin: str,
    reviewed_by: str | None,
    force: bool,
) -> int:
    errors: list[str] = []
    if reviewed_by is not None and not valid_handle(reviewed_by):
        print(f"ERROR: invalid GitHub handle {reviewed_by!r} for --reviewed-by")
        return 1
    locales = resolve_target_locales(locale_args, errors)
    base = load_locale(SOURCE_LOCALE, errors)
    if errors:
        print_errors(errors)
        return 1
    existing = [
        locale for locale in locales if (STATUS_DIR / f"{locale}.json").exists()
    ]
    if existing and not force:
        print(
            "ERROR: manifest already exists for "
            + ", ".join(existing)
            + " (use --force to rebuild)"
        )
        return 1

    for locale in locales:
        locale_errors: list[str] = []
        locale_resources = load_locale(locale, locale_errors)
        if locale_errors:
            print_errors(locale_errors)
            return 1
        entries: dict[str, dict[str, Any]] = {}
        for key in sorted(base):
            if not base[key].translatable or key not in locale_resources:
                continue
            entries[key] = {
                "origin": origin,
                "reviewed_by": reviewed_by,
                "source_sha256": digest(base[key]),
                "target_sha256": digest(locale_resources[key]),
            }
        write_manifest(locale, entries)
        print(
            f"{locale}: wrote {len(entries)} entries (origin={origin}, "
            f"reviewed_by={reviewed_by if reviewed_by is not None else 'none'})"
        )
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Maintain OneHZ translation status manifests and docs."
    )
    subparsers = parser.add_subparsers(dest="command", required=True)

    subparsers.add_parser(
        "check", help="validate strings, manifests, and fallback rules"
    )
    subparsers.add_parser(
        "report", help="print the status table and triage lists"
    )
    audit_parser = subparsers.add_parser(
        "audit", help="run advisory translation quality checks"
    )
    audit_parser.add_argument("locales", nargs="*", metavar="locale")

    docs_parser = subparsers.add_parser(
        "write-docs",
        help="regenerate the status and glossary blocks in docs/TRANSLATIONS.md",
    )
    docs_parser.add_argument(
        "--check", action="store_true", help="fail if the generated block is stale"
    )

    set_parser = subparsers.add_parser(
        "set", help="update one manifest entry from the current XML"
    )
    set_parser.add_argument("locale")
    set_parser.add_argument("key")
    set_parser.add_argument("--origin", required=True, choices=ORIGINS)
    review_group = set_parser.add_mutually_exclusive_group()
    review_group.add_argument(
        "--reviewed-by", metavar="HANDLE", help="GitHub handle that reviewed the string"
    )
    review_group.add_argument(
        "--clear-review", action="store_true", help="clear reviewed_by"
    )

    sync_parser = subparsers.add_parser(
        "sync", help="reconcile manifests with XML and refresh hashes"
    )
    sync_parser.add_argument("locales", nargs="*", metavar="locale")
    sync_parser.add_argument(
        "--origin",
        default="ai",
        choices=ORIGINS,
        help="origin for newly added entries (default: ai)",
    )
    sync_parser.add_argument(
        "--reviewed-by",
        metavar="HANDLE",
        help="reviewed_by for newly added entries",
    )

    prune_parser = subparsers.add_parser(
        "prune", help="remove manifest entries absent from the locale XML"
    )
    prune_parser.add_argument("locales", nargs="*", metavar="locale")

    init_parser = subparsers.add_parser(
        "init", help="create manifests from the current XML"
    )
    init_parser.add_argument("locales", nargs="*", metavar="locale")
    init_parser.add_argument("--origin", default="ai", choices=ORIGINS)
    init_parser.add_argument("--reviewed-by", metavar="HANDLE")
    init_parser.add_argument(
        "--force", action="store_true", help="overwrite existing manifests"
    )
    return parser


def main(argv: list[str] | None = None) -> int:
    configure_output()
    args = build_parser().parse_args(argv)
    if args.command == "check":
        return run_check()
    if args.command == "report":
        return run_report()
    if args.command == "audit":
        return run_audit(args.locales)
    if args.command == "write-docs":
        return run_write_docs(args.check)
    if args.command == "set":
        return run_set(
            args.locale,
            args.key,
            args.origin,
            args.reviewed_by,
            args.clear_review,
        )
    if args.command == "sync":
        return run_sync(args.locales, args.origin, args.reviewed_by)
    if args.command == "prune":
        return run_prune(args.locales)
    if args.command == "init":
        return run_init(args.locales, args.origin, args.reviewed_by, args.force)
    return 2


if __name__ == "__main__":
    sys.exit(main())
