# Translation assets

This directory holds the non-string files that support the translation workflow:

- `status/<locale>.json` — per-key origin and review manifests validated by
  `scripts/translations.py`.
- `glossary/terms.tsv` — preferred term per concept and locale. The table in
  `docs/TRANSLATIONS.md` is generated from it.
- `glossary/keep.txt` — terms that must stay untranslated in every locale.
- `glossary/identical.tsv` — keys intentionally identical to English, with a reason.
- `glossary/length.tsv` — justified exceptions to the short-label length audit.
- `prompts/` — reusable prompts for AI-assisted translation and review.

Contributor-facing documentation lives in
[docs/TRANSLATIONS.md](../docs/TRANSLATIONS.md). AI-assisted reviews are quality gates,
not human reviews: they never set `reviewed_by` in the status manifests.
