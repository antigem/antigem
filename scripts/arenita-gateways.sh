#!/usr/bin/env bash
# Arenita — gateways de modelos gratis: FreeLLMAPI + OmniRoute
# Se corre DENTRO del entorno Linux de Arenita (terminal de la app), no en una PC.
#
# Uso:
#   arenita-gateways.sh instalar [omniroute|freellmapi|ambos]
#   arenita-gateways.sh iniciar  [omniroute|freellmapi]
#   arenita-gateways.sh estado
#   arenita-gateways.sh config   # imprime los datos para pegar en Arenita
#   arenita-gateways.sh arena    # conectar Arena API (oficial) a Claude Code/Codex/OpenCode
#   arenita-gateways.sh arena-config
#
# Qué hace cada uno (ver ARENITA-GATEWAYS.md para el análisis completo):
#   OmniRoute   http://127.0.0.1:20128/v1  (panel en /)   npm: omniroute
#   FreeLLMAPI  http://127.0.0.1:3001/v1   (panel en /)   npx: freellmapi
# Ambos son servidores Node locales compatibles con OpenAI (y Anthropic/Gemini).
# No dan tokens por sí solos: agrupan las cuotas gratis de TUS cuentas/claves.
set -euo pipefail

OMNI_PORT="${OMNI_PORT:-20128}"
FREE_PORT="${FREE_PORT:-3001}"
LOG_DIR="${HOME}/.arenita-gateways"
mkdir -p "$LOG_DIR"

decir() { printf '\n== %s\n' "$*"; }

asegurar_node() {
  if command -v node >/dev/null 2>&1; then
    decir "Node $(node --version) listo"
    return
  fi
  decir "Instalando Node LTS (una sola vez)…"
  if command -v pkg >/dev/null 2>&1; then
    pkg install -y nodejs-lts
  elif command -v apt-get >/dev/null 2>&1; then
    apt-get update && apt-get install -y nodejs npm
  else
    echo "No encontré pkg ni apt-get. Instalá Node 20+ a mano y reintentá." >&2
    exit 1
  fi
}

instalar_omniroute() {
  asegurar_node
  decir "Instalando OmniRoute (npm global)…"
  npm install -g omniroute
  decir "OmniRoute instalado: $(omniroute --version 2>/dev/null || echo ok)"
}

instalar_freellmapi() {
  asegurar_node
  decir "Descargando FreeLLMAPI (npx, queda en caché de npm)…"
  # Solo descarga y muestra ayuda; el servidor se arranca con 'iniciar'.
  npx --yes freellmapi --help >/dev/null 2>&1 || true
  decir "FreeLLMAPI listo para arrancar con: $0 iniciar freellmapi"
}

corriendo() { # puerto -> 0 si responde
  curl -fsS -m 2 "http://127.0.0.1:$1/v1/models" >/dev/null 2>&1
}

iniciar() {
  arena() {
  asegurar_node || true
  decir "Conectando Arena API (script oficial de platform.arena.ai)…"
  decir "Se abre el navegador para iniciar sesión con TU cuenta. La clave queda en tu teléfono, nunca en el chat."
  local tmp="$LOG_DIR/arena-setup.sh"
  curl -fsSL https://platform.arena.ai/setup.sh -o "$tmp"
  head -1 "$tmp" | grep -q '^#!' || { echo "El script de Arena no parece válido, no lo ejecuto." >&2; exit 1; }
  bash "$tmp"
  arena_config
}

arena_config() {
  cat <<'EOF'

== Arena API en Arenita
OpenCode / Codex (formato OpenAI):
  URL base: https://api.arena.ai/v1
  Clave:    tu clave de Arena (panel platform.arena.ai)
  Modelo:   coding-router-preview  (o el modelo que elijas en su panel)
Claude Code (formato Anthropic):
  ANTHROPIC_BASE_URL=https://api.arena.ai
  ANTHROPIC_AUTH_TOKEN=<tu clave de Arena>
Ojo: Arena API cobra créditos por uso; los créditos gratis de cuenta nueva
no están garantizados. Revisá tu saldo en platform.arena.ai antes de usar.
EOF
}

case "${1:-}" in
    omniroute)
      if corriendo "$OMNI_PORT"; then decir "OmniRoute ya corre en :$OMNI_PORT"; return; fi
      decir "Arrancando OmniRoute en http://127.0.0.1:$OMNI_PORT (panel) …"
      nohup omniroute >"$LOG_DIR/omniroute.log" 2>&1 &
      ;;
    freellmapi)
      if corriendo "$FREE_PORT"; then decir "FreeLLMAPI ya corre en :$FREE_PORT"; return; fi
      decir "Arrancando FreeLLMAPI en http://127.0.0.1:$FREE_PORT (panel) …"
      # Sin Docker en el teléfono: se corre directo con Node vía npx.
      PORT="$FREE_PORT" HOST=127.0.0.1 nohup npx --yes freellmapi >"$LOG_DIR/freellmapi.log" 2>&1 &
      ;;
    *) echo "Uso: $0 iniciar [omniroute|freellmapi]" >&2; exit 1 ;;
  esac
  sleep 3
  estado
}

estado() {
  decir "Estado"
  if corriendo "$OMNI_PORT"; then echo "  OmniRoute   CORRIENDO  http://127.0.0.1:$OMNI_PORT/v1"
  else echo "  OmniRoute   detenido   (iniciar: $0 iniciar omniroute)"; fi
  if corriendo "$FREE_PORT"; then echo "  FreeLLMAPI  CORRIENDO  http://127.0.0.1:$FREE_PORT/v1"
  else echo "  FreeLLMAPI  detenido   (iniciar: $0 iniciar freellmapi)"; fi
  echo "  Registros: $LOG_DIR/"
}

config() {
  cat <<EOF

== Pegar en Arenita (una sola vez por gateway)

1) OpenCode → Ajustes → OpenCode → Proveedores → Proveedor personalizado:
   Nombre: OmniRoute (gratis)   URL base: http://127.0.0.1:$OMNI_PORT/v1
   Clave:  la del panel de OmniRoute (o "omniroute" si no pide)
   Modelo: auto   (o auto/coding)
   Nombre: FreeLLMAPI (gratis)  URL base: http://127.0.0.1:$FREE_PORT/v1
   Clave:  la clave unificada freellmapi-… del panel → Keys
   Modelo: auto

2) Claude Code (usa el formato Anthropic de ambos gateways):
   ANTHROPIC_BASE_URL=http://127.0.0.1:$OMNI_PORT
   ANTHROPIC_AUTH_TOKEN=<clave del panel>
   o con FreeLLMAPI: npx freellmapi setup-claude --url http://127.0.0.1:$FREE_PORT --api-key <clave unificada>

3) Codex: proveedor personalizado con la misma URL /v1 y modelo auto.

4) Antigravity (agy): NO acepta endpoint personalizado; sigue con tu cuenta
   Google. Los gateways alimentan a OpenCode, Claude Code y Codex.

Antes de chatear: abrí el panel del gateway en el navegador de Arenita,
conectá al menos una cuenta gratis (Groq, Gemini, OpenRouter…) y recién
ahí hay modelos. Sin cuentas conectadas no hay tokens, aunque el video
diga "9.000 millones".
EOF
}

arena() {
  asegurar_node || true
  decir "Conectando Arena API (script oficial de platform.arena.ai)…"
  decir "Se abre el navegador para iniciar sesión con TU cuenta. La clave queda en tu teléfono, nunca en el chat."
  local tmp="$LOG_DIR/arena-setup.sh"
  curl -fsSL https://platform.arena.ai/setup.sh -o "$tmp"
  head -1 "$tmp" | grep -q '^#!' || { echo "El script de Arena no parece válido, no lo ejecuto." >&2; exit 1; }
  bash "$tmp"
  arena_config
}

arena_config() {
  cat <<'EOF'

== Arena API en Arenita
OpenCode / Codex (formato OpenAI):
  URL base: https://api.arena.ai/v1
  Clave:    tu clave de Arena (panel platform.arena.ai)
  Modelo:   coding-router-preview  (o el modelo que elijas en su panel)
Claude Code (formato Anthropic):
  ANTHROPIC_BASE_URL=https://api.arena.ai
  ANTHROPIC_AUTH_TOKEN=<tu clave de Arena>
Ojo: Arena API cobra créditos por uso; los créditos gratis de cuenta nueva
no están garantizados. Revisá tu saldo en platform.arena.ai antes de usar.
EOF
}

case "${1:-}" in
  instalar)
    case "${2:-ambos}" in
      omniroute) instalar_omniroute ;;
      freellmapi) instalar_freellmapi ;;
      ambos) instalar_omniroute; instalar_freellmapi ;;
      *) echo "Uso: $0 instalar [omniroute|freellmapi|ambos]" >&2; exit 1 ;;
    esac
    config
    ;;
  iniciar) iniciar "${2:-}" ;;
  estado) estado ;;
  config) config ;;
  arena) arena ;;
  arena-config) arena_config ;;
  *) echo "Uso: $0 [instalar|iniciar|estado|config|arena|arena-config]" >&2; exit 1 ;;
esac
