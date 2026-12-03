#!/usr/bin/env bash
# Detecta una suite de tests que termina y nunca sale del proceso (Rp-app, T27).
#
# Es un DETECTOR, no un arreglo: no sube timeouts, no convierte el cuelgue en éxito y no
# forma parte del gate de CI. Cuando el conteo de XML deja de moverse y Gradle sigue vivo,
# vuelca `jps` y `jstack` de todos los JVM y mata la corrida con un código de salida propio,
# para que el artefacto nombre el hilo bloqueado en vez de esperar a que Gradle la mate a los 30 min.
#
# Uso: scripts/test-hang-probe.sh :app:testDirectDebugUnitTest [argumentos de Gradle...]
#      scripts/test-hang-probe.sh --self-check
#
# Variables: OUT_DIR (por defecto build/hang-probe/<fecha>), RESULTS_DIR
#   (por defecto app/build/test-results/testDirectDebugUnitTest), MIN_TESTS (1),
#   STABLE_SECONDS (45), DWELL_SECONDS (25), MAX_SECONDS (1800).
#
# Códigos de salida: 0 la corrida salió sola; 3 cuelgue detectado; 124 tope de tiempo; otro, el de Gradle.
set -uo pipefail
cd "$(dirname "$0")/.."

OUT_DIR="${OUT_DIR:-build/hang-probe/$(date +%Y%m%d-%H%M%S)}"
RESULTS_DIR="${RESULTS_DIR:-app/build/test-results/testDirectDebugUnitTest}"
MIN_TESTS="${MIN_TESTS:-1}"
STABLE_SECONDS="${STABLE_SECONDS:-45}"
DWELL_SECONDS="${DWELL_SECONDS:-25}"
MAX_SECONDS="${MAX_SECONDS:-1800}"

dump() { # $1 = etiqueta; $2 = pid de la corrida
  jps -l >"$OUT_DIR/jps-$1.txt" 2>&1
  local pid
  for pid in $(jps -l 2>/dev/null | awk -v self="$2" '$1 != self && $0 !~ /sun\.tools\.jps\.Jps|Jps$/ {print $1}'); do
    jstack "$pid" >"$OUT_DIR/jstack-$1-$pid.txt" 2>&1
  done
}

count_tests() { # solo XML escritos DESPUÉS de esta corrida: los de la anterior dispararían un falso positivo
  find "$RESULTS_DIR" -name 'TEST-*.xml' -newer "$OUT_DIR/start.stamp" 2>/dev/null |
    xargs grep -ho 'tests="[0-9]*"' 2>/dev/null |
    grep -o '[0-9]*' | awk '{s+=$1} END{print s+0}'
}

probe() { # $@ = comando a ejecutar en segundo plano
  mkdir -p "$OUT_DIR" || exit 9
  touch "$OUT_DIR/start.stamp"
  local start now elapsed count="" stable_since cmd_pid
  start=$(date +%s)
  "$@" >"$OUT_DIR/gradle.log" 2>&1 &
  cmd_pid=$!
  while kill -0 "$cmd_pid" 2>/dev/null; do
    now=$(date +%s); elapsed=$((now - start))
    local c; c=$(count_tests)
    if [[ "$c" != "$count" ]]; then count=$c; stable_since=$now; fi
    if [[ "$c" -ge "$MIN_TESTS" ]] && [[ $((now - stable_since)) -ge "$STABLE_SECONDS" ]]; then
      echo "TESTS_STABLE count=$c stable_for=$((now - stable_since))s elapsed=${elapsed}s -> jstack"
      dump dump1 "$cmd_pid"
      sleep "$DWELL_SECONDS"
      if kill -0 "$cmd_pid" 2>/dev/null; then
        echo "HANG_DETECTED tests=$c still_alive_after=$(( $(date +%s) - start ))s artifacts=$OUT_DIR"
        dump dump2 "$cmd_pid"
        pkill -P "$cmd_pid" 2>/dev/null; kill "$cmd_pid" 2>/dev/null; wait "$cmd_pid" 2>/dev/null
        echo "NOTA: el daemon de Gradle puede seguir trabajando; './gradlew --stop' si molesta."
        return 3
      fi
    fi
    if [[ "$elapsed" -ge "$MAX_SECONDS" ]]; then
      echo "MAX_SECONDS_REACHED elapsed=${elapsed}s artifacts=$OUT_DIR"
      dump max "$cmd_pid"
      pkill -P "$cmd_pid" 2>/dev/null; kill "$cmd_pid" 2>/dev/null; wait "$cmd_pid" 2>/dev/null
      return 124
    fi
    sleep 10
  done
  wait "$cmd_pid"
  local rc=$?
  echo "EXITED rc=$rc elapsed=$(( $(date +%s) - start ))s artifacts=$OUT_DIR"
  tail -15 "$OUT_DIR/gradle.log"
  return "$rc"
}

self_check() {
  local tmp rc
  tmp=$(mktemp -d) || exit 9
  mkdir -p "$tmp/results"
  # Un "Gradle" falso: escribe los XML como una suite que termina y después no sale nunca.
  OUT_DIR="$tmp/out" RESULTS_DIR="$tmp/results" MIN_TESTS=1 STABLE_SECONDS=2 DWELL_SECONDS=2 \
    probe bash -c 'printf "<testsuite tests=\"3\" failures=\"0\"/>\n" >"'$tmp'/results/TEST-fake.xml"; sleep 120'
  rc=$?
  if [[ "$rc" -ne 3 ]] || ! compgen -G "$tmp/out/jstack-dump1-*.txt" >/dev/null; then
    echo "SELF_CHECK_FAILED rc=$rc artifacts=$tmp/out" >&2
    ls -1 "$tmp/out" >&2
    return 1
  fi
  rm -rf "$tmp"
  echo "SELF_CHECK_OK: el detector distingue una suite que termina y no sale (jstack volcado, exit 3)."
}

if [[ "${1:-}" == "--self-check" ]]; then
  self_check; exit $?
fi

if [[ $# -lt 1 ]]; then
  echo "Uso: scripts/test-hang-probe.sh <tarea de Gradle> [argumentos...]" >&2
  echo "     scripts/test-hang-probe.sh --self-check" >&2
  exit 2
fi

probe ./gradlew --console=plain "$@"
