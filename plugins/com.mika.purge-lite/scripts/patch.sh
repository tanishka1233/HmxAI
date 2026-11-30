#!/bin/sh
# Do surgery: Replace literal string. Automatic backup, counting verification, atomic writing; if it doesn’t match, it won’t be written.
# The parameters are in the JSON file ($1 or $MIKA_ARGS_FILE). Here we only use sed to select fields and do not rely on jq.
args="$1"
[ -n "$args" ] || args="$MIKA_ARGS_FILE"

# Take JSON string field. Do not use sed's \| alternation: toybox's sed is not supported, and the value will never be obtained on a real machine.
field() {
    raw=$(awk -v key="$1" '
    BEGIN { pat = "\"" key "\"[[:space:]]*:[[:space:]]*\"" }
    {
        if (match($0, pat) == 0) next
        rest = substr($0, RSTART + RLENGTH)
        out = ""
        for (i = 1; i <= length(rest); i++) {
            c = substr(rest, i, 1)
            if (c == "\\") { out = out "\\" substr(rest, i + 1, 1); i++; continue }
            if (c == "\"") break
            out = out c
        }
        printf "%s", out
        exit
    }' "$args")
    printf '%b' "$raw" | sed 's/\\"/"/g'
}
num() {
    sed -n "s/.*\"$1\"[[:space:]]*:[[:space:]]*\([0-9][0-9]*\).*/\1/p" "$args" 2>/dev/null | head -1
}

path=$(field path)
find=$(field find)
repl=$(field replace)
expect=$(num expect)
# If expect is not filled in, it will be counted once: I would rather reject it than replace all fragments with the same name at once.
[ -n "$expect" ] || expect=1

command -v awk >/dev/null 2>&1 || { echo "error: awk is not available on this device, so patch cannot run"; exit 7; }

if [ -z "$path" ]; then echo "error: path is required"; exit 2; fi
if [ -z "$find" ]; then echo "error: find is required"; exit 2; fi
if [ ! -f "$path" ]; then echo "error: not a file: $path"; exit 3; fi

size=$(wc -c < "$path" 2>/dev/null)
if [ "$size" -gt 2097152 ] 2>/dev/null; then
    echo "error: file is larger than 2MB ($size bytes), refusing to patch"
    exit 6
fi

plugindir="$(cd "$(dirname "$0")/.." && pwd)"
backupdir="$plugindir/.runtime/backups"
mkdir -p "$backupdir" || { echo "error: cannot create $backupdir"; exit 7; }

tmp="$plugindir/.runtime/patch.$$"
cnt="$plugindir/.runtime/patch.count.$$"
trap 'rm -f "$tmp" "$cnt"' EXIT

# Use ENVIRON to pass the string, bypassing the backslash escape of awk -v; index() is a literal match, not a regular match
FIND="$find" REPL="$repl" CNTF="$cnt" awk '
BEGIN { find = ENVIRON["FIND"]; repl = ENVIRON["REPL"]; n = 0 }
{
    line = $0; out = ""; rest = line
    while ((i = index(rest, find)) > 0) {
        out = out substr(rest, 1, i - 1) repl
        rest = substr(rest, i + length(find))
        n++
    }
    print (out rest)
}
END { printf "%d\n", n > ENVIRON["CNTF"]; close(ENVIRON["CNTF"]) }
' "$path" > "$tmp" || { echo "error: awk failed"; exit 8; }

hits=$(cat "$cnt" 2>/dev/null)
[ -n "$hits" ] || hits=0

echo "file: $path"
echo "matches: $hits"

if [ "$hits" -eq 0 ]; then
    echo "refused: the text was not found, nothing was written"
    exit 4
fi
if [ "$hits" -ne "$expect" ]; then
    echo "refused: expected $expect match(es), found $hits — nothing was written"
    exit 5
fi

stamp=$(date +%Y%m%d-%H%M%S)
base=$(basename "$path")
bak="$backupdir/${base}.${stamp}.bak"
cp "$path" "$bak" || { echo "error: backup failed, nothing was written"; exit 9; }

mv "$tmp" "$path" || { echo "error: write failed; original is at $bak"; exit 10; }

newsize=$(wc -c < "$path" 2>/dev/null)
echo "backup: $bak"
echo "bytes: $size -> $newsize"

# Read it immediately after writing it back to prove that this is what has been changed.
echo "--- after ---"
grep -n -F "$repl" "$path" 2>/dev/null | head -5

echo "restore with: restore  {\"path\": \"$path\"}"
