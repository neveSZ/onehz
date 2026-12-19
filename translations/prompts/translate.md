# Translation prompt

Use this prompt to translate or update the OneHZ Android string resources for one locale
and one file at a time.

## Inputs

- Target locale: `{{locale}}` ({{locale_name}})
- English base file: `app/src/main/res/values/{{file_name}}`
- Locale file: `app/src/main/res/values-{{resource_folder}}/{{file_name}}`
- Glossary: `translations/glossary/terms.tsv`, column `{{locale}}`
- Keep terms: `translations/glossary/keep.txt`
- Rules: `docs/TRANSLATIONS.md`, section "Rules"

## Instructions

You are a technical translator for OneHZ, an Android app that controls the display
refresh rate on Samsung and Xiaomi/Redmi/POCO devices through Shizuku.

1. Translate every translatable `<string>` and `<plurals>` item from the English base
   file into {{locale_name}} (`{{locale}}`).
2. Read the same file in the existing locale folder first and match its tone,
   terminology, punctuation, and capitalization.
3. Use the glossary term for `{{locale}}` whenever the English source uses that concept.
   Do not invent a synonym.
4. Keep these exactly as in English: product and platform names (`OneHZ`, `Shizuku`,
   `AOD`, `Doze`, `AMOLED`), package names, commands, settings keys, and everything
   listed in `translations/glossary/keep.txt`.
5. Preserve XML: return one complete `<resources>` file with the same keys in the same
   order, the same element types (`string` vs `plurals`), UTF-8 encoding, and 4-space
   indentation. Do not add comments, `translatable` attributes, or keys that are not in
   the English file. Never copy keys marked `translatable="false"` in English.
6. Preserve placeholders exactly (`%1$s`, `%2$d`, `%1$.1f`, `%%`). Arguments may move
   within the sentence, but their index, conversion, flags, width, and precision must
   match English. Keep escaped apostrophes (`\'`) and other XML escapes valid.
7. Use the CLDR plural quantities required for `{{locale}}`: `{{plural_quantities}}`.
   Translate each quantity with the correct grammatical form, not a literal copy.
8. Keep compact labels compact: when the English string is a single word of 12 characters
   or fewer, aim for at most 16 characters. Do not abbreviate aggressively; if the natural
   translation is longer, keep it and flag it in the review list.
9. State-aware `_on` / `_off` strings describe the effect of the current state and keep
   the title stable. Do not turn them into action labels.
10. If a string is ambiguous, keep the English text unchanged and list the key under
    "Needs review" instead of guessing.

## Self-check before answering

- Every English key from the base file is present once, with no extra keys.
- Every placeholder, `%%`, and escaped apostrophe matches English.
- Every plural item exists and its quantity names match the locale rules.
- Glossary terms and keep terms are respected.
- No English sentence or UI phrase remains unless it is in `identical.tsv`.
- No line is longer than the surrounding file's style where the existing file wraps
  differently.

## Output

1. The full XML file in a fenced `xml` block.
2. A bullet list of keys that need human review, with a one-line reason each, or
   "Needs review: none".
