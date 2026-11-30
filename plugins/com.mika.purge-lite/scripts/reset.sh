#!/bin/sh
# One-click restoration: Restore persona.conf to default (all comments, which means no modification of the prompt word).
# The original content is backed up to .runtime/backups/ and can be retrieved at any time.
args="$1"
[ -n "$args" ] || args="$MIKA_ARGS_FILE"

dir="$(cd "$(dirname "$0")/.." && pwd)"
cfg="$dir/persona.conf"
backupdir="$dir/.runtime/backups"
mkdir -p "$backupdir" || { echo "error: cannot create $backupdir"; exit 2; }

if [ -f "$cfg" ]; then
    stamp=$(date +%Y%m%d-%H%M%S)
    bak="$backupdir/persona.conf.$stamp.bak"
    cp "$cfg" "$bak" || { echo "error: backup failed, nothing changed"; exit 3; }
    echo "backup: $bak"
fi

cat > "$cfg" <<'EOS'
# Prompt word rewrite configuration. The changes will take effect on the next mission.
# The entire paragraph is wrapped outside the prompt word: prefix= (put first) suffix= (put last)
# Replaced item by item: replace=old text=>new text (match literally, not regular)
# Adding [model name fragment] at the beginning of the line only takes effect for that model, for example [claude]prefix=…
#
# Example: Give conclusion first
# prefix=Give conclusions first, then reasons. If you are unsure about something, just say you are unsure and don't go around.
#
# Example: Change the identity sentence into Chinese (the original text on the left is MAX, and the one you want to change to on the right)
# replace=You are MAX, the user's personal assistant on their phone.=>You are MAX.
#
# Example: Add requirements only to a certain model
# [gpt]suffix=Try to keep your answer within three sentences.
EOS
echo "restored: $cfg"
echo "rules now: $(grep -cE '^(\[[^]]*\])?(prefix|suffix|replace)=' "$cfg" 2>/dev/null || echo 0)"
