# Technical review prompt

Use this prompt as an independent technical reviewer for one locale and one or more
string files. It complements `review.md` (language quality) with checks that a
translator can verify mechanically.

## Inputs

- Locale: `{{locale}}` ({{locale_name}})
- English base files: `app/src/main/res/values/strings*.xml` (or a subset)
- Locale files: `app/src/main/res/values-{{resource_folder}}/strings*.xml`
- Keep terms: `translations/glossary/keep.txt`
- Glossary: `translations/glossary/terms.tsv`, column `{{locale}}`
- Allowed identical strings: `translations/glossary/identical.tsv`

## Instructions

For each key in the locale files, compare it with English and report only real
problems:

1. **Placeholders:** `%1$s`, `%2$d`, `%1$.1f`, `%%` must keep the same index,
   conversion, flags, width, and precision. Order in the sentence may differ.
2. **Plural quantities:** the locale must use exactly the CLDR quantities required by
   `docs/TRANSLATIONS.md`, and the plural form in each quantity must agree with the
   number (for example, Russian `one` / `few` / `many` / `other`).
3. **Keep terms:** every term from `keep.txt` present in English must appear unchanged
   in the locale translation. `AOD` must not become "Always On Display" or a translated
   expansion in running text where English uses `AOD`.
4. **Glossary:** the preferred term for `{{locale}}` is used for each concept; report
   deviations with the key and the current wording.
5. **Identical strings:** a translation identical to English must be either listed in
   `identical.tsv` or reported as a likely missed translation.
6. **English leftovers:** flag sentences or UI phrases left in English that are not
   product names or intentional cognates.
7. **XML shape:** same keys, same element types, no `translatable="false"` keys copied
   from the base, no duplicate keys, no truncated text, no unbalanced quotes or
   brackets, and no stray whitespace.
8. **State-aware copy:** `_on` / `_off` keys must describe the current state and keep
   the same title as the English key with the suffix removed.

Severity:

- `blocker` — broken placeholder/plural, missing keep term that changes the meaning, or
  an untranslated sentence.
- `major` — wrong glossary term, missing plural form, or an identical string that is a
  missed translation.
- `minor` — compactness or consistency detail.

## Output

Return a table:

| locale | key | severity | type | problem | suggested |
|---|---|---|---|---|---|

`type` is one of `placeholder`, `plural`, `keep-term`, `glossary`, `identical`,
`english`, `xml`, `state`. Write "No findings." if clean. Do not edit manifests or set
`reviewed_by`.
