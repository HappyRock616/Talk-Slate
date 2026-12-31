#!/bin/bash
# Speed test of the debug app on a connected phone. Plays nothing.
#   bench.sh push <model folder> [voice.safetensors ...]   put a model and voices on the phone
#   bench.sh knobs [key=value ...]                         engine settings for the next run (none: defaults)
#   bench.sh run <name> <voice> [sentences file] [passes] [extra am arguments]
#   bench.sh pull <name> <folder>                          copy the WAVs back
set -e
export MSYS_NO_PATHCONV=1
ADB="${ADB:-adb}"; APP=app.talkslate.tts.debug; MODEL=english_2026-10_wer_rl
HERE="$(cd "$(dirname "$0")" && pwd)"
sh_() { "$ADB" shell "$@"; }
into() { # <local file> <path under files/>
  local tmp="/data/local/tmp/talkslate-check"
  "$ADB" push -q "$(cygpath -m "$1" 2>/dev/null || echo "$1")" "$tmp" >/dev/null
  sh_ "run-as $APP sh -c 'mkdir -p files/$(dirname "$2") && cat > files/$2' < $tmp"
  sh_ "truncate -s 0 $tmp"
}
case "$1" in
push) shift; m="$1"; shift
  for f in "$m"/*; do into "$f" "models/$MODEL/$(basename "$f")"; done
  for v in "$@"; do into "$v" "models/$MODEL/voices/$(basename "$v")"; done
  sh_ "run-as $APP sh -c 'printf %s $MODEL > files/models/current'"
  sh_ "run-as $APP sh -c 'ls -l files/models/$MODEL files/models/$MODEL/voices'" ;;
knobs) shift; t="$(mktemp)"; printf '%s\n' "$@" > "$t"; into "$t" dev/engine-knobs.properties ;;
run) name="$2"; voice="$3"; s="${4:-$HERE/sentences.txt}"; passes="${5:-1}"; shift; shift; shift; shift || true; shift || true
  into "$s" bench/sentences.txt
  "$ADB" logcat -c
  sh_ "am start-foreground-service -n $APP/app.talkslate.tts.devbench.EngineBenchService --es voice $voice --es sentences sentences.txt --es run $name --ei passes $passes --ez exit true $*" >/dev/null
  timeout "${WAIT:-100}" "$ADB" logcat -v brief -s B1Bench:V PocketEngine:V StreamPerf:V AndroidRuntime:E 2>/dev/null | sed -u 's/([ 0-9]*)//' | sed -u '/done run=\|failed run=\|bad request\|FATAL/q' ;;
pull) mkdir -p "$3"; for f in $(sh_ "run-as $APP ls files/bench/out/$2" | tr -d '\r'); do "$ADB" exec-out run-as $APP cat "files/bench/out/$2/$f" > "$3/$2-$f"; done; ls "$3" | grep "^$2-" ;;
esac
