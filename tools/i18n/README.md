# Translation tools / Translation tool

These commands use only the Python 3.10+ standard library. They need neither a JDK nor an Android SDK and can be run from the repository root.

These commands only rely on the Python 3.10+ standard library and do not require JDK or Android SDK. They can be run in the root directory of the warehouse.

```sh
python3 tools/i18n/translations.py check
python3 tools/i18n/translations.py export --output translations.csv
python3 -m unittest discover -s tools/i18n -v
```

## Resource checks / Resource check

`check` compares `string`, `plurals` and `string-array` entries in `strings*.xml` with the default English `values/` folder. It reports missing and extra keys by resource type, allows entries to move between files, and excludes default entries marked `translatable="false"`. It also detects malformed XML, duplicate resources, invalid plural quantities, a missing plural `other` item, array length differences and dropped format arguments.

The placeholder check is intentionally lightweight: it compares the **number** of substitutions in strings, array items and the plural `other` form. A literal percent written as `%%` is text rather than a substitution and is not counted. It does not require a particular argument order and does not compare every plural form. Languages may use different plural categories; for example, Arabic uses six categories and its `one` and `two` forms may omit a numeric argument. Array lengths must match, but plural category sets need not match English.

The Persian catalog has received an initial linguistic review. Review it in context on a device before release, especially security, privacy, payments and irreversible actions.

Language folders are discovered automatically, including legacy Android language codes and BCP 47 folders such as `values-b+zh+Hant`. Configuration overlays such as `values-night` and `values-zh-v31` are ignored. The current repository has **11 UI languages**, including Arabic and Persian with right-to-left text; `check` reports the number it actually discovers.

Exit codes are **0** for success, **1** for reported translation differences and **2** for invalid resources or I/O errors. The `cli (Python)` job in [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) runs these tests and this check on Python 3.12.

This tool does **not** replace `app/src/test/.../StringResourcesTest.kt`. The JVM tests remain authoritative for exact placeholder sets where applicable, CLDR plural categories and app language registration. Folder discovery alone cannot prove that a language is registered by the app. Run the JVM tests after editing translations:

```sh
./gradlew :app:testDebugUnitTest --tests 'com.hmx.assistant.i18n.StringResourcesTest'
```

`check` Compares strings, plurals, and string arrays in each language `strings*.xml` against English `values/`, reporting missing and redundant ones by resource type key. Items can be moved across files; items marked `translatable="false"` in English are not included in the comparison. The tool also checks for XML syntax, duplicate resources, illegal plural quantifiers, missing `other`, array length differences, and missing format parameters.

The placeholder check only performs **quantitative comparison**: covering ordinary strings, array items, and plural `other` items. The literal percent sign (`%%`) of the written text is not counted in the replacement parameters. The order of parameters is not required to be consistent, and all plural forms are not forced to be consistent item by item. Different languages ​​can use different plural categories. For example, Arabic has six categories, and the forms `one` and `two` do not need to write numeric parameters. The length of the array must be consistent, but the plural category set is not required to be consistent with English.

The tool automatically discovers language directories, supports old Android language codes and `values-b+zh+Hant` such as BCP 47 directories, and ignores `values-night`, `values-zh-v31` and other configuration override directories. There are currently **11 UI languages** in the repository, including Arabic and Persian written from right to left; `check` will report the actual number of languages ​​found.

Return code: **0** means passing, **1** means translation differences are found, **2** means invalid resources or file read and write errors. Existing [`.github/workflows/ci.yml`](../../.[[2]]]) `cli (Python)` job will run tool tests and resource checks under Python 3.12.

This tool is not a replacement for `app/src/test/.../StringResourcesTest.kt`. The precise placeholder set of applicable resources, CLDR pluralization rules, and App language registration are still subject to the JVM test; merely discovering a resource catalog does not prove that a language is registered in App. After modifying the translation, run the JVM test above.

## Reference CSV / Translation table

`export` writes UTF-8 CSV with a BOM for spreadsheet applications. Its columns are:

- `key`, `type`: resource name and type.
- `item`: blank for a string, a quantity for a plural, or a zero-based array index.
- `source`: default English file relative to the resource directory.
- `context`: XML comments immediately before the English entry.
- One column per discovered resource folder: `values`, `values-zh`, `values-b+zh+Hant`, then the other languages, including `values-ar`.

Each plural quantity and array item gets its own row. Quantities used only by a translation are included; missing items remain blank rather than being filled with English. Inline XML, Android backslash escapes, placeholders, commas, newlines and right-to-left text are preserved as cell content. The parent directory of `--output` must exist, and an existing file is overwritten.

The CSV is for reading and translation review only, **not for automatic import**. Do not commit generated CSV files. Edit the XML resources, preserve their escaping and formatting arguments, then run both the Python checks and the JVM resource tests.

`export` generates CSV with UTF-8 BOM, which is convenient for spreadsheet software to open. Columns include:

- `key`, `type`: Resource name and type.
- `item`: Leave the string blank, fill in the quantifier for the plural, and fill in the subscript starting from zero for the array.
- `source`: The path of the English source file relative to the resource directory.
- `context`: The adjacent XML annotation before the English entry.
- One column for each actually discovered resource directory: `values`, `values-zh`, `values-b+zh+Hant`, then other languages ​​including `values-ar`.

Each plural quantifier and array item occupies a separate line; plural quantifiers that are only used in a certain language will also be exported, and missing items will be left blank and English will not be automatically backfilled. Inline XML, Android backslash escaping, placeholders, commas, line breaks, and right-to-left text are all preserved in cells. The parent directory of `--output` must already exist, and the file with the same name will be overwritten.

CSV is only for reading and translation verification. **Automatic import is not supported**. Do not submit the generated CSV to the warehouse. When contributing translations, please modify XML, retain escaping and formatting parameters, and then run Python checks and JVM resource tests.
