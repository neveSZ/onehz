# Terminology consistency prompt

Use this prompt to unify vocabulary across all string files of one locale after
translating new strings.

## Inputs

- Locale: `{{locale}}` ({{locale_name}})
- Locale strings: `app/src/main/res/values-{{resource_folder}}/strings*.xml`
- Glossary: `translations/glossary/terms.tsv`, column `{{locale}}`
- Rules: `docs/TRANSLATIONS.md`, section "Rules"

## Instructions

Read every string in the locale files and build the actual vocabulary used by the app.

1. For each concept in the glossary, count how many strings use the preferred term and
   list other variants that appear (case and inflection aside), with example keys.
2. Report variants that should be unified. For each, give the key, the current wording,
   the suggested wording, and why it is the same concept.
3. Check the profile names, the platform term for battery saver, `Sleep` as the feature
   name versus `Doze` as the Android state, and the `_on` / `_off` titles.
4. List recurring English words that are not in `keep.txt` and are not intentional
   cognates (for example, unexplained "rate", "default", or "hold").
5. List concepts that appear frequently in the strings but are missing from the
   glossary, with a proposed row for each locale column (`terms.tsv` format).

Do not change the meaning of a string and do not rewrite sentences that are already
consistent. Prefer the wording that is already dominant in the locale.

## Output

Return four sections:

- **Canonical terms** — a compact table `concept | preferred | used | notes`.
- **Deviations** — `key | current | suggested | reason`.
- **Unexplained English** — `key | text | note`.
- **Glossary additions** — rows in `en`, `pt-BR`, `es`, `de`, `ru`, `zh-CN`, `id`,
  `notes` format.

Write "No findings." for an empty section. Do not edit manifests or set `reviewed_by`.
