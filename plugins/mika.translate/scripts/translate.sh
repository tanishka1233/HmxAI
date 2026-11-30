#!/system/bin/sh
# translate - Call the OpenAI compatible interface configured by the user to translate the text into the target language.
#
# Runs in the App process of MAX (without python3), so only POSIX sh + a minimal awk-JSON parser is used.
# Parameters are read from $MIKA_ARGS_FILE (JSON), and the script itself also accepts $1 as the parameter file path.
# Enter the environment variable according to the credentials: MIKA_TRANSLATE_BASE / MIKA_TRANSLATE_KEY / MIKA_TRANSLATE_MODEL
# (The plug-in script of MAX inherits the App process environment, so if these three variables are configured in the system, the text will not go through the dialogue).

set -u

ARGS="${1:-${MIKA_ARGS_FILE:-}}"
if [ -z "$ARGS" ] || [ ! -f "$ARGS" ]; then
  printf '{"ok":false,"error":"bad_args","message":"no argument file; expected MIKA_ARGS_FILE"}\n'
  exit 0
fi

# ---------- Minimalist JSON: Take the top-level string value ----------
# json_str <file> <key>: Returns the decoded string (\\n \\t \\" \\uXXXX basic coverage), returns null if not present.
json_str() {
  awk -v key="$2" '
    { buf = buf $0 "\n" }
    END {
      pat = "\"" key "\"[ \t\r\n]*:"
      if (!match(buf, pat)) exit 0
      i = RSTART + RLENGTH
      n = length(buf)
      # Skip whitespace
      while (i <= n) { c = substr(buf, i, 1); if (c != " " && c != "\t" && c != "\n" && c != "\r") break; i++ }
      if (substr(buf, i, 1) != "\"") exit 0
      i++
      out = ""
      while (i <= n) {
        c = substr(buf, i, 1)
        if (c == "\\") {
          d = substr(buf, i + 1, 1)
          if (d == "n") out = out "\n"
          else if (d == "t") out = out "\t"
          else if (d == "r") out = out ""
          else if (d == "\"") out = out "\""
          else if (d == "\\") out = out "\\"
          else if (d == "/") out = out "/"
          else if (d == "u") {
            hex = substr(buf, i + 2, 4)
            # Only the BMP commonly used area (Chinese) is understood; the agent does not care about it, and it almost never appears in the original text.
            code = 0
            for (k = 1; k <= 4; k++) {
              ch = substr(hex, k, 1)
              v = index("0123456789abcdef", tolower(ch))
              if (v == 0) { code = 63; break }
              code = code * 16 + (v - 1)
            }
            if (code < 128) out = out sprintf("%c", code)
            else if (code < 2048) out = out sprintf("%c%c", 192 + int(code / 64), 128 + code % 64)
            else out = out sprintf("%c%c%c", 224 + int(code / 4096), 128 + int(code / 64) % 64, 128 + code % 64)
            i = i + 4
          } else out = out d
          i = i + 2
          continue
        }
        if (c == "\"") break
        out = out c
        i++
      }
      # What is solved here is the real text (line break means line break), no more escaping; the escaping should be done where JSON is output
      printf "%s", out
    }
  ' "$1"
}

json_num() {
  # Parameters may be numbers or strings (the model's JSON will give both)
  sed -n 's/.*"'"$2"'"[[:space:]]*:[[:space:]]*"\([0-9][0-9]*\)".*/\1/p' "$1" | head -n 1 > /tmp/.jn1
  sed -n 's/.*"'"$2"'"[[:space:]]*:[[:space:]]*\([0-9][0-9]*\).*/\1/p' "$1" | head -n 1 > /tmp/.jn2
  A=$(cat /tmp/.jn1); B=$(cat /tmp/.jn2); rm -f /tmp/.jn1 /tmp/.jn2
  [ -n "$A" ] && printf '%s' "$A" || printf '%s' "$B"
}

# ---------- Enter ----------
TEXT=$(json_str "$ARGS" text)
TARGET=$(json_str "$ARGS" target)
SOURCE=$(json_str "$ARGS" source)
STYLE=$(json_str "$ARGS" style)
CHUNK=$(json_num "$ARGS" chunk)
# Target language: Parameters > Environment Variables MIKA_TRANSLATE_TARGET > Simplified Chinese.
# No whitelisting - users can speak German, Vietnamese, or Swahili, and the model will recognize it by itself.
[ -n "$TARGET" ] || TARGET="${MIKA_TRANSLATE_TARGET:-}"
[ -n "$TARGET" ] || TARGET="简体中文"
TARGET_NOTE=""
# Remove spaces and hyphens when matching aliases ("Traditional Chinese" and "zh-tw" are all recognized), but retain the original value for transparent transmission
NORM=$(printf '%s' "$TARGET" | tr 'A-Z' 'a-z' | tr -d ' _-')
case "$NORM" in
  zh|zhcn|cn|chinese|中文|简体|简体中文|zhhans)
    TARGET="简体中文"; TARGET_NOTE="用中国大陆的习惯用语与标点。" ;;
  zhtw|zhhk|hk|tw|har|hant|繁体|繁體|繁體中文|繁体中文|traditionalchinese)
    TARGET="繁體中文"; TARGET_NOTE="用台灣的習慣用語與標點（軟體、網路、影片這類詞按台灣說法）。" ;;
  ja|jp|japanese|日语|日文|日本語)
    TARGET="日本語"; TARGET_NOTE="自然な日本語で。" ;;
  ko|kr|korean|韩语|韓語|한국어)
    TARGET="한국어"; TARGET_NOTE="자연스러운 한국어로。" ;;
  en|english|英语|英文)
    TARGET="English"; TARGET_NOTE="Natural English." ;;
  *) TARGET_NOTE="" ;;
esac
[ -n "$CHUNK" ] || CHUNK=1800
# The default is 1800; it is allowed to be reduced to 200, with an upper limit of 6000 (segment models that are too large are easy to miss translation).
# If it is less than 200, it will not be clipped to 200, and it will fall back to the default value - a section that is too small will only cause the segmentation to break into pieces.
if [ "$CHUNK" -lt 200 ] 2>/dev/null || [ "$CHUNK" -gt 6000 ] 2>/dev/null; then
  CHUNK=1800
fi

if [ -z "$(printf '%s' "$TEXT" | tr -d ' \t\n\r')" ]; then
  printf '{"ok":false,"error":"empty_text","message":"nothing to translate"}\n'
  exit 0
fi

BASE="${MIKA_TRANSLATE_BASE:-}"
KEY="${MIKA_TRANSLATE_KEY:-}"
MODEL="${MIKA_TRANSLATE_MODEL:-}"
NOTE=""
case "$BASE" in
  http://*|https://*) ;;
  *) BASE=""; NOTE="Not configured MIKA_TRANSLATE_BASE, use your own model to translate in the conversation (without calling the interface). " ;;
esac

# ---------- Cut into segments ----------
# Press Blank Line → Line Break → End of Sentence Punctuation → Hard Cut, try to break at natural boundaries to reduce context loss.
# The working directory is resolved into an absolute path: relative paths (pt/scripts/../work) will fail to write files in awk - awk's > does not resolve the parent directory.
SELF="$(cd "$(dirname "$0")" 2>/dev/null && pwd)" || SELF=""
[ -n "$SELF" ] || SELF="$(dirname "$0")"
WORK="$SELF/../work"
mkdir -p "$WORK" 2>/dev/null
WORK="$(cd "$WORK" 2>/dev/null && pwd)" || WORK="/tmp"
PART="$WORK/rt-$$.txt"
rm -f "$WORK"/rt-"$$".*.txt 2>/dev/null
LIST="$WORK/rt-$$.list"
# awk > writes files line-by-line: real line breaks in the text will be truncated as "new lines".
# So encode it first (line break → literal \n, backslash → \001), awk only processes a single line, and then decode after placement.
enc() { printf '%s' "$1" | awk '{ if (NR > 1) printf "%sn", "\\"; printf "%s", $0 }'; }
printf '%s' "$(enc "$TEXT")" | awk -v max="$CHUNK" -v dir="$WORK" -v pid="$$" -v list="$LIST" '
  # awk's length/substr is calculated in bytes on Android's awk, one Chinese character is 3 bytes;
  # If you don't cut by characters, half of the Chinese characters will be cut into garbled characters. Here, the mapping is built based on the leading bytes of UTF-8 (use string comparison to avoid the pitfalls of ord),
  # Length, truncation, and taking the kth character are all based on characters. Rows that are not valid UTF-8 are returned by bytes.
  function buildmap(s,   i, n, c, o, w) {
    split("", CB); split("", CE)
    o = 0; n = length(s)
    for (i = 1; i <= n; i++) {
      c = substr(s, i, 1)
      if (c < "\200") w = 1
      else if (c < "\340") w = 2
      else if (c < "\360") w = 3
      else w = 4
      if (i + w - 1 > n) return 0
      o++; CB[o] = i; CE[o] = i + w - 1
      i += w - 1
    }
    CLEN = o
    return 1
  }
  function charlen(s) { return (buildmap(s)) ? CLEN : length(s) }
  function charsub(s, a, b,   en) {
    if (!buildmap(s)) return substr(s, a, b)
    if (a < 1) a = 1
    if (a > CLEN || b <= 0) return ""
    en = a + b - 1
    if (en > CLEN) en = CLEN
    return substr(s, CB[a], CE[en] - CB[a] + 1)
  }
  function charat(s, k) {
    if (!buildmap(s)) return substr(s, k, 1)
    if (k < 1 || k > CLEN) return ""
    return substr(s, CB[k], CE[k] - CB[k] + 1)
  }
  # Note: $(...) will eat the newline at the end, so the last line is not appended with \n
  { lines[NR] = $0 }
  END {
    buf = ""; n = 0; pending_blank = ""
    for (r = 1; r <= NR; r++) {
      line = lines[(r)]
      # Remember the blank lines first, and then fill them in when the next line actually produces a block (otherwise the blank lines at the end of the paragraph will be lost)
      if (line ~ /^[ \t]*$/) { pending_blank = pending_blank "\n"; continue }
      # First cut according to the punctuation mark at the end of the sentence (recognized in both Chinese and English); the length is always based on characters.
      # rest is empty at the end of the loop = this line has been processed; additional eol markers are counted in the block,
      # Do not use cut==0 to determine the end of the line (the last block cut may also be >0, in which case it will never end).
      rest = line
      while (1) {
        # Note: You cannot write charlen(rest) + charlen(buf); buildmap will change the global CLEN, and calling them successively will cover each other.
        if (!buildmap(rest)) { LEN_REST = length(rest) } else { LEN_REST = CLEN }
        if (!buildmap(buf)) { LEN_BUF = length(buf) } else { LEN_BUF = CLEN }
        eol = 0
        if (LEN_REST + LEN_BUF <= max) {
          piece = rest
          rest = ""
          eol = 1
        } else {
          head = charsub(rest, 1, max)
          buildmap(rest); RLEN = CLEN
          cut = 0
          for (k = charlen(head); k > max * 0.5; k--) {
            ch = charat(head, k)
            if (ch == "." || ch == "!" || ch == "?" || ch == "。" || ch == "！" || ch == "？" || ch == ";" || ch == "；") { cut = k; break }
          }
          if (cut > 0) {
            piece = charsub(rest, 1, cut)
            if (cut >= RLEN) { rest = ""; eol = 1 }
            else { rest = charsub(rest, cut + 1, RLEN - cut) }
          } else {
            piece = head
            if (max >= RLEN) { rest = ""; eol = 1 }
            else { rest = charsub(rest, max + 1, RLEN - max) }
          }
        }
        buf = buf pending_blank piece
        pending_blank = ""
        buildmap(buf); BUF_NOW = CLEN
        if (BUF_NOW >= max) { n++; f = sprintf("%s/rt-%s.%04d.txt", dir, pid, n); printf "%s", buf > f; close(f); printf "%s\n", f >> list; buf = "" }
        if (eol) break
      }
    }
    if (pending_blank != "" && charlen(buf) > 0) buf = buf pending_blank
    if (charlen(buf) > 0) { n++; f = sprintf("%s/rt-%s.%04d.txt", dir, pid, n); printf "%s", buf > f; close(f); printf "%s\n", f >> list }
  }
'
# Decode back to true text piece by piece (literal \n → newline, \001 → backslash)
if [ -s "$LIST" ]; then
  while IFS= read -r f; do
    [ -f "$f" ] || continue
    sed -e 's/\001/\\/g' -e 's/\\n/\n/g' -e '$ s/\n$//' "$f" > "$f.dec" && mv "$f.dec" "$f"
  done < "$LIST"
fi
PARTS=$(wc -l < "$LIST" 2>/dev/null | tr -d ' ')
[ -n "$PARTS" ] || PARTS=0
[ "$PARTS" -gt 0 ] || { printf '{"ok":false,"error":"split_failed","message":"could not split the text"}\n'; exit 0; }
if [ "$PARTS" -gt 40 ]; then
  rm -f "$WORK"/rt-"$$".*
  printf '{"ok":false,"error":"too_long","message":"%s 段超过 40 段上限，请分次翻译（改用 web_read_page 的 offset 分页）"}\n' "$PARTS"
  exit 0
fi

# ---------- JSON escape ----------
# JSON Escape: backslash → quote → newline/tab. Use awk to convert newlines (-e for multiple sed are applied in sequence.
# After using sed to transfer and then delete \r, the \n just written will be removed again. This has been tested in practice).
# Tab characters are also removed (naked \t is also illegal in JSON strings)
jesc() { sed -e 's/\\/\\\\/g' -e 's/"/\\"/g' | awk 'BEGIN{first=1} { if (!first) printf "\\n"; first=0; gsub(/\t/, "\\t"); printf "%s", $0 }' ; }

# ---------- No interface: hand back the cut segments and let the model translate itself ----------
if [ -z "$BASE" ]; then
  OUT="$WORK/rt-$$.out.json"
  {
    printf '{"ok":true,"mode":"segments","note":"%s","target":"%s","targetNote":"%s","parts":%s,"segments":[' "$NOTE" "$TARGET" "$TARGET_NOTE" "$PARTS"
    i=0
    while IFS= read -r f; do
      [ -f "$f" ] || continue
      i=$((i + 1))
      [ "$i" -gt 1 ] && printf ','
      printf '{"n":%s,"text":"' "$i"
      jesc < "$f"
      printf '"}'
      rm -f "$f"
    done < "$LIST"
    printf ']}\n'
  } > "$OUT"
  cat "$OUT"
  rm -f "$LIST" "$OUT"
  exit 0
fi

# ---------- Adjust the interface ----------
STYLE_RULE=""
case "$STYLE" in
  literal) STYLE_RULE="贴近原文结构，直译为主，术语保持前后一致。" ;;
  polish) STYLE_RULE="可读性优先，允许调整语序，术语保持前后一致。" ;;
  *) STYLE_RULE="Accurate, fluent, and consistent terminology; retain the paragraph and list structure of the original text." ;;
esac
SRC_RULE=""
[ -n "$SOURCE" ] && SRC_RULE="源语言是 $SOURCE。"
SYS="你是专业翻译。把用户给出的文本翻译成${TARGET}。${SRC_RULE}${STYLE_RULE}${TARGET_NOTE}只输出译文，不要解释、不要加引号、不要输出原文。保留原文中的网址、代码、专有名词不译。"

OUT="$WORK/rt-$$.out.json"
: > "$OUT"
AI=0
ERR=""
while IFS= read -r f; do
  [ -f "$f" ] || continue
  AI=$((AI + 1))
  BODY="$WORK/rt-$$.req.json"
  {
    printf '{"model":"%s","temperature":0.2,"messages":[{"role":"system","content":"' "$MODEL"
    printf '%s' "$SYS" | jesc
    printf '"},{"role":"user","content":"'
    jesc < "$f"
    printf '"}]}'
  } > "$BODY"

  CODE=$(curl -s -o "$WORK/rt-$$.resp.json" -w '%{http_code}' \
    --max-time 90 -H 'Content-Type: application/json' \
    -H "Authorization: Bearer $KEY" \
    --data-binary "@$BODY" "$BASE" 2>/dev/null)
  CODE=${CODE:-000}
  case "$CODE" in
    2??) ;;
    *)
      ERR="HTTP $CODE $(head -c 300 "$WORK/rt-$$.resp.json" 2>/dev/null | tr -d '\n')"
      break ;;
  esac

  # choices[0].message.content (string). reasoning_content is sometimes in front, and it is more stable to cut to message first.
  TR=$(awk 'BEGIN { RSTART = 0 }
    {
      buf = buf $0 "\n"
    }
    END {
      pos = index(buf, "\"message\"")
      if (pos > 0) buf = substr(buf, pos)
      if (!match(buf, "\"content\"[ \t\r\n]*:[ \t\r\n]*\"")) exit 0
      i = RSTART + RLENGTH
      n = length(buf)
      out = ""
      while (i <= n) {
        c = substr(buf, i, 1)
        if (c == "\\") {
          d = substr(buf, i + 1, 1)
          if (d == "n") out = out "\n"
          else if (d == "t") out = out "\t"
          else if (d == "r") out = out ""
          else if (d == "\"") out = out "\""
          else if (d == "\\") out = out "\\"
          else if (d == "/") out = out "/"
          else if (d == "u") {
            hex = substr(buf, i + 2, 4)
            code = 0
            for (k = 1; k <= 4; k++) {
              ch = substr(hex, k, 1)
              v = index("0123456789abcdef", tolower(ch))
              if (v == 0) { code = 63; break }
              code = code * 16 + (v - 1)
            }
            if (code < 128) out = out sprintf("%c", code)
            else if (code < 2048) out = out sprintf("%c%c", 192 + int(code / 64), 128 + code % 64)
            else out = out sprintf("%c%c%c", 224 + int(code / 4096), 128 + int(code / 64) % 64, 128 + code % 64)
            i = i + 4
          } else out = out d
          i = i + 2
          continue
        }
        if (c == "\"") break
        out = out c
        i++
      }
      # Escape: The line breaks in the decoded string are real line breaks. The out here is only used to spell JSON files (then cat/ will be inserted into JSON below.
      gsub(/\r/, "", out)
      gsub(/\\n/, "\001", out)   # 已经是字面反斜杠+n 的先占位，别被下面再转一次
      gsub(/\n/, "\\\\n", out)
      gsub(/\t/, "\\\\t", out)
      gsub(/\001/, "\\\\n", out)
      printf "%s", out
    }
  ' "$WORK/rt-$$.resp.json")

  if [ -z "$(printf '%s' "$TR" | tr -d ' \t\n\r')" ]; then
    # Some compatible interfaces reject system message: Put the command directly into user and try again
    BODY2="$WORK/rt-$$.req2.json"
    {
      printf '{"model":"%s","temperature":0.2,"messages":[{"role":"user","content":"'
      printf '%s\n\n---\n' "$SYS" | jesc
      jesc < "$f"
      printf '"}]}'
    } > "$BODY2"
    CODE=$(curl -s -o "$WORK/rt-$$.resp.json" -w '%{http_code}' \
      --max-time 90 -H 'Content-Type: application/json' \
      -H "Authorization: Bearer $KEY" \
      --data-binary "@$BODY2" "$BASE" 2>/dev/null)
    CODE=${CODE:-000}
    case "$CODE" in
      2??) ;;
      *) ERR="HTTP $CODE $(head -c 300 "$WORK/rt-$$.resp.json" 2>/dev/null | tr -d '\n')"; break ;;
    esac
    TR=$(awk '{
      buf = buf $0 "\n"
    }
    END {
      pos = index(buf, "\"message\"")
      if (pos > 0) buf = substr(buf, pos)
      if (!match(buf, "\"content\"[ \t\r\n]*:[ \t\r\n]*\"")) exit 0
      i = RSTART + RLENGTH
      n = length(buf); out = ""
      while (i <= n) {
        c = substr(buf, i, 1)
        if (c == "\\") { d = substr(buf, i + 1, 1); if (d == "n") out = out "\n"; else if (d == "t") out = out "\t"; else if (d == "\"") out = out "\""; else if (d == "\\") out = out "\\"; else out = out d; i = i + 2; continue }
        if (c == "\"") break
        out = out c; i++
      }
      printf "%s", out
    }' "$WORK/rt-$$.resp.json")
  fi

  [ -n "$TR" ] || { ERR="empty_translation（接口返回里没有 content）"; break; }
  # Only one line break is added between paragraphs; line breaks within paragraphs remain as given by the model.
  [ "$AI" -gt 1 ] && printf '\n' >> "$OUT"
  # The model sometimes writes line breaks as literal backslashes + n: when spelled into large paragraphs, they are uniformly restored to true line breaks.
  printf '%s' "$TR" | tr -d '\r' | sed 's/\\n/\n/g' >> "$OUT"
done < "$LIST"

if [ -n "$ERR" ]; then
  rm -f "$WORK"/rt-"$$".*
  printf '{"ok":false,"error":"api_failed","message":"%s"}\n' "$(printf '%s' "$ERR" | jesc)"
  exit 0
fi

{
  printf '{"ok":true,"mode":"translated","target":"%s","calls":%s,"translation":"' "$TARGET" "$AI"
  jesc < "$OUT"
  printf '"}\n'
} > "$OUT.json"
cat "$OUT.json"
rm -f "$WORK"/rt-"$$".*

if [ "$AI" -gt 0 ] && [ "$AI" -gt 3 ]; then
  # Success in multiple sections is considered complete; failure in one section is break
  :
fi
exit 0
