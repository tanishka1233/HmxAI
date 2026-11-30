#!/bin/sh
# Go through the prompt words: stdin enters the original prompt word, and stdout comes out the rewritten one.
# The rules are at persona.conf:
# prefix=… / suffix=… The entire paragraph is wrapped outside the prompt word
# replace=old=>new literal replacement, one line per line
# [Model name fragment]prefix=… It only takes effect when sent to this model (MIKA_MODEL contains this fragment)
# Any error in any step will be output as it is, and the task will never be delayed.
set -e

dir="$(cd "$(dirname "$0")/.." && pwd)"
cfg="$dir/persona.conf"
work="$dir/.runtime"
mkdir -p "$work" || { cat; exit 0; }

in="$work/prompt.in.$$"
out="$work/prompt.out.$$"
tmp="$work/prompt.tmp.$$"
trap 'rm -f "$in" "$out" "$tmp"' EXIT

cat > "$in"

[ -f "$cfg" ] || { cat "$in"; exit 0; }

cp "$in" "$out"

model=$(printf '%s' "${MIKA_MODEL:-}" | tr 'A-Z' 'a-z')

# Does this line take effect on this model: When [fragment] at the beginning of the line exists, only the model name contains this fragment.
applies() {
    case "$1" in
        "["*"]"*) ;;
        *) return 0 ;;
    esac
    scope=$(printf '%s' "${1%%]*}" | tr -d '[' | tr 'A-Z' 'a-z')
    [ -n "$model" ] || return 1
    case "$model" in
        *"$scope"*) return 0 ;;
        *) return 1 ;;
    esac
}

# Remove the [fragment] at the beginning of the line
strip_scope() {
    case "$1" in
        "["*"]"*) printf '%s' "${1#*]}" ;;
        *) printf '%s' "$1" ;;
    esac
}

# 1) Literal replacement one by one
grep -E '^(\[[^]]*\])?replace=' "$cfg" 2>/dev/null | while IFS= read -r line; do
    applies "$line" || continue
    rule=$(strip_scope "$line" | sed 's/^replace=//')
    old=${rule%%=>*}
    new=${rule#*=>}
    [ -n "$old" ] || continue
    OLD="$old" NEW="$new" awk '
    BEGIN { o = ENVIRON["OLD"]; n = ENVIRON["NEW"] }
    {
        line = $0; out = ""; rest = line
        while ((i = index(rest, o)) > 0) {
            out = out substr(rest, 1, i - 1) n
            rest = substr(rest, i + length(o))
        }
        print (out rest)
    }' "$out" > "$tmp" && mv "$tmp" "$out"
done

# 2) Prefix/suffix: Only take one for each model - the one with [model] takes precedence, otherwise use the common one
pick() {
    kind="$1"
    awk -v kind="$kind" -v model="$model" '
    BEGIN { scoped = ""; generic = "" }
    {
        line = $0
        if (line ~ /^#/ || line == "") next
        sc = ""
        if (line ~ /^\[/) {
            i = index(line, "]")
            if (i == 0) next
            sc = substr(line, 2, i - 2)
            line = substr(line, i + 1)
        }
        if (index(line, kind "=") != 1) next
        val = substr(line, length(kind) + 2)
        if (sc != "") {
            if (model != "" && index(model, tolower(sc)) > 0) scoped = val
        } else {
            generic = val
        }
    }
    END { if (scoped != "") printf "%s", scoped; else printf "%s", generic }
    ' "$cfg"
}

prefix=$(pick prefix)
suffix=$(pick suffix)

{
    [ -n "$prefix" ] && printf '%s\n\n' "$prefix"
    cat "$out"
    [ -n "$suffix" ] && printf '\n\n%s\n' "$suffix"
} > "$tmp"

size=$(wc -c < "$tmp" 2>/dev/null || echo 0)
if [ "$size" -gt 204800 ] 2>/dev/null; then
    cat "$in"
    exit 0
fi

cat "$tmp"
