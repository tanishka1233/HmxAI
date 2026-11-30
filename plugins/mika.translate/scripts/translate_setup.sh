#!/system/bin/sh
# doc - For plug-in skills: print out the documentation in the plug-in directory (there are no reading materials other than cat in App, please go here).
# Originally I wanted to use cat, but I kept this placeholder so that I could retrieve it by chapter when the number of documents increases; now only the entire document is supported.
set -u
ARGS="${1:-${MIKA_ARGS_FILE:-}}"
NAME=$(sed -n 's/.*"name"[[:space:]]*:[[:space:]]*"\([a-z_]*\)".*/\1/p' "$ARGS" 2>/dev/null | head -n 1)
[ -n "$NAME" ] || NAME="translate-setup"
DIR="$(dirname "$0")/../docs"
FILE="$DIR/$NAME.md"
if [ ! -f "$FILE" ]; then
  printf '{"ok":false,"error":"not_found","message":"没有这个文档：%s（可用：translate-setup）"}\n' "$NAME"
  exit 0
fi
printf '{"ok":true,"name":"%s","text":"' "$NAME"
sed -e 's/\\/\\\\/g' -e 's/"/\\"/g' "$FILE" | sed -e ':a' -e 'N' -e '$!ba' -e 's/\n/\\n/g' -e 's/\r//g' -e 's/\t/\\t/g'
printf '"}\n'
