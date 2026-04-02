#!/data/data/com.termux/files/usr/bin/bash
# OpenClaw Phone Bridge - connects Termux to OpenClaw Hands app
# Usage: phone <command> [args...]

PHONE_URL="http://127.0.0.1:19876"

cmd="$1"
shift 2>/dev/null

case "$cmd" in
  status)
    curl -s --connect-timeout 5 "$PHONE_URL/status"
    ;;
  tap)
    curl -s -X POST "$PHONE_URL/tap" -d "$1,$2"
    ;;
  swipe)
    curl -s -X POST "$PHONE_URL/swipe" -d "$1,$2,$3,$4,${5:-300}"
    ;;
  type)
    curl -s -X POST "$PHONE_URL/type" -d "$*"
    ;;
  speak)
    curl -s -X POST "$PHONE_URL/speak" -d "$*"
    ;;
  screenshot)
    curl -s --connect-timeout 10 "$PHONE_URL/screenshot" -o "${1:-/tmp/screen.jpg}" && echo "Saved to ${1:-/tmp/screen.jpg}"
    ;;
  back)
    curl -s -X POST "$PHONE_URL/back"
    ;;
  home)
    curl -s -X POST "$PHONE_URL/home"
    ;;
  recents)
    curl -s -X POST "$PHONE_URL/recents"
    ;;
  scroll-up)
    curl -s -X POST "$PHONE_URL/swipe" -d "${1:-360},800,${1:-360},200,500"
    ;;
  scroll-down)
    curl -s -X POST "$PHONE_URL/swipe" -d "${1:-360},200,${1:-360},800,500"
    ;;
  text)
    curl -s "$PHONE_URL/text"
    ;;
  ui)
    curl -s "$PHONE_URL/ui-tree"
    ;;
  click)
    curl -s -X POST "$PHONE_URL/click-text" -d "$*"
    ;;
  apps)
    curl -s "$PHONE_URL/apps"
    ;;
  open)
    curl -s -X POST "$PHONE_URL/open-app" -d "$1"
    ;;
  shell)
    curl -s -X POST "$PHONE_URL/shell" -d "$*"
    ;;
  live-start)
    echo "Starting Live AI..."
    curl -s -X POST "$PHONE_URL/live-start" -d "$*"
    ;;
  live-stop)
    echo "Stopping Live AI..."
    curl -s -X POST "$PHONE_URL/live-stop"
    ;;
  live-status)
    curl -s "$PHONE_URL/live-status"
    ;;
  live-ask)
    curl -s -X POST "$PHONE_URL/live-ask" -d "$*"
    ;;
  live-key)
    curl -s -X POST "$PHONE_URL/live-key" -d "$1"
    echo "API key saved"
    ;;
  live)
    # Convenience: start live, show status, or stop
    if [ "$1" = "stop" ]; then
      curl -s -X POST "$PHONE_URL/live-stop"
    elif [ "$1" = "status" ]; then
      curl -s "$PHONE_URL/live-status"
    elif [ "$1" = "key" ]; then
      curl -s -X POST "$PHONE_URL/live-key" -d "$2"
      echo "API key saved"
    elif [ "$1" = "ask" ]; then
      shift
      curl -s -X POST "$PHONE_URL/live-ask" -d "$*"
    else
      curl -s -X POST "$PHONE_URL/live-start" -d "$*"
    fi
    ;;
  *)
    echo "OpenClaw Phone Bridge"
    echo "Usage: phone <command> [args]"
    echo ""
    echo "Eyes:"
    echo "  screenshot [file]     Take screenshot"
    echo "  text                  Read screen text"
    echo "  ui                    Get UI tree"
    echo ""
    echo "Hands:"
    echo "  tap X Y               Tap at coordinates"
    echo "  swipe X1 Y1 X2 Y2    Swipe gesture"
    echo "  click <text>          Click element by text"
    echo "  type <text>           Type text"
    echo ""
    echo "Feet:"
    echo "  back                  Go back"
    echo "  home                  Go home"
    echo "  recents               Show recents"
    echo "  scroll-up/down        Scroll"
    echo "  open <package>        Open app"
    echo "  apps                  List apps"
    echo ""
    echo "Mouth:"
    echo "  speak <text>          Text to speech"
    echo ""
    echo "Live AI (NVIDIA Nemotron + Magpie TTS):"
    echo "  live-key <key>        Set NVIDIA API key"
    echo "  live-start            Start live voice conversation"
    echo "  live-start magpie     Start with Magpie TTS"
    echo "  live-stop             Stop live conversation"
    echo "  live-status           Check live conversation state"
    echo "  live-ask <text>       Ask AI directly (text, no voice)"
    echo "  live [stop|status|key|ask]"
    echo ""
    echo "Other:"
    echo "  status                Server status"
    echo "  shell <cmd>           Run shell command"
    ;;
esac
