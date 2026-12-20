# Arenita + FreeLLMAPI + OmniRoute — análisis e integración

Pedido de Lenner (2026-12-20, video de @antonspain.ia): integrar los dos repos
con Arenita para usarlos en OpenCode, Antigravity u otro agente.

## Qué son de verdad (estudiados 2026-12-20)

| | FreeLLMAPI | OmniRoute |
|---|---|---|
| Repo | `tashfeenahmed/freellmapi` (MIT, TypeScript/Node 20+) | `diegosouzapw/OmniRoute` (MIT, TypeScript/Next.js) |
| Qué es | Router local que apila cuotas gratis de ~87 proveedores tras un endpoint `/v1` compatible OpenAI + Anthropic (`/v1/messages`) + Gemini (`/v1beta`) + Ollama | Gateway local compatible OpenAI/Anthropic/Gemini, ~350 proveedores (150+ con nivel gratis), combos con fallback, modelo `auto` |
| Puerto | `127.0.0.1:3001` (panel + API) | `127.0.0.1:20128` (panel + API en `/v1`) |
| Instalación | Docker (oficial) o Node/`npx freellmapi`; setup por agente: `npx freellmapi setup-claude …` | `npm install -g omniroute && omniroute`, o Docker |
| Claves | Las tuyas, cifradas AES-256-GCM en SQLite; afuera solo una clave unificada `freellmapi-…` | Las tuyas, cifradas; clave del panel |
| Cifra del video | "7.400 M tokens/mes" | "1.600 M tokens/mes" |

**La verdad de las cifras:** ninguno regala tokens. Son la suma teórica de las
cuotas gratis de decenas de proveedores **si te registrás en todos y pegás
cada clave**. Sin cuentas conectadas, un gateway recién instalado no responde
nada (salvo algún proveedor sin clave ocasional). Los modelos buenos tienen
los límites diarios más chicos: la calidad baja durante el día y se recupera
al reiniciar la cuota. Y ojo con los términos de cada proveedor y con que los
niveles gratis suelen usar tus datos para mejorar/entrenar sus modelos.

## Cómo encaja con Arenita (la buena noticia)

Arenita ya trae la mitad hecha, heredada de AntiGem:

- **OpenCode**: el puente (`agy_ide_bridge/pkg/opencode/providers.go`) ya
  soporta **proveedores personalizados** OpenAI/Anthropic-compatibles y los
  entrega a OpenCode como config extra sin tocar `~/.config/opencode`.
  Un gateway es, para OpenCode, un proveedor personalizado más con
  `baseURL=http://127.0.0.1:<puerto>/v1`.
- **Claude Code**: acepta `ANTHROPIC_BASE_URL` + token; ambos gateways hablan
  el formato Anthropic, así que Claude Code puede correr sobre modelos gratis
  (responde el modelo del pool, no Claude de verdad; los alias `claude-*`
  son rutas).
- **Codex**: proveedores personalizados en el puente; mismo `/v1`, modelo `auto`.
- **Antigravity (`agy`)**: **no** acepta endpoint personalizado; es el hub
  cerrado de Google con tu cuenta. No hay forma legítima de meterle un
  gateway. Sigue como está.
- **DeepSeek Harness**: mismo patrón OpenAI-compatible si se quiere.

Lo que faltaba era **correr los gateways dentro del teléfono**: son servidores
Node y el entorno Linux de Arenita (bootstrap Termux, sin root) puede correr
Node. Docker no existe en el teléfono, así que va la ruta npm/npx directa.

## Implementado

`scripts/arenita-gateways.sh` — pensado para correr en la terminal de Arenita:

```bash
arenita-gateways.sh instalar ambos   # Node LTS si falta + omniroute + freellmapi
arenita-gateways.sh iniciar omniroute
arenita-gateways.sh iniciar freellmapi
arenita-gateways.sh estado
arenita-gateways.sh config           # datos exactos para pegar en Arenita
```

Flujo para Lenner, una sola vez por gateway:

1. Instalar e iniciar el gateway desde la terminal de Arenita.
2. Abrir su panel (`127.0.0.1:20128` o `:3001`) en el navegador de Arenita y
   conectar cuentas gratis: empezar por Groq + Gemini (AI Studio) +
   OpenRouter con límite de crédito 0 (imposible gastar). Con 3–5 cuentas ya
   hay pool real; no hace falta registrarse en 87.
3. En OpenCode → Proveedores → personalizado, pegar URL/clave/modelo `auto`
   que imprime `config`. Igual para Claude Code/Codex si quiere.
4. Chatear: si un proveedor se queda sin cuota (429), el gateway pasa solo
   al siguiente. Eso es el verdadero valor: **no quedarse sin agente**.

## Límites honestos

- **Peso en el teléfono:** OmniRoute es Next.js completo; en un ZTE puede ir
  justo de RAM junto al agente. FreeLLMAPI declara ~40 MB RSS en reposo,
  más liviano. Recomendación: probar primero **FreeLLMAPI**; OmniRoute si se
  quiere su catálogo/combos y el teléfono aguanta. No correr ambos a la vez
  salvo necesidad: duplican pool y gasto.
- **Sin compilar ni probar en el ZTE todavía:** el script está verificado con
  `bash -n`; la instalación real (npm en Termux arm64, arranque, panel) se
  confirma en el teléfono de Lenner. Algunos paquetes npm con binarios
  nativos pueden fallar en Termux; si pasa, el registro queda en
  `~/.arenita-gateways/`.
- **Catálogo FreeLLMAPI:** gratis = foto mensual (modelos con 30 días de
  atraso); el feed en vivo es pago ($19/año). No pagar: el mensual alcanza.
- **Privacidad:** el código y los prompts salen hacia cada proveedor gratis
  conectado, con sus términos. Nada sensible por el pool gratis.
- Siguiente nivel posible (etapa aparte, si Lenner quiere): botón en Ajustes
  de Arenita "Modelos gratis" que instale/arranque el gateway y cree el
  proveedor personalizado solo, sin terminal. Eso toca UI + puente Go y se
  hace como cambio propio, no copiando código de ninguno de los dos repos
  (ambos MIT: se pueden usar como programas instalados sin problema).

## Correcciones 2026-12-20 (rama `arenita`)

- **Arena API (`arena`)**: `platform.arena.ai/setup.sh` está detrás de
  Cloudflare y puede responder HTTP 403 (página "has sido bloqueado", típico
  en datos móviles o IPs compartidas). Ahora el script descarga con
  User-Agent de navegador, informa el código HTTP y si la respuesta es una
  página de bloqueo, valida que lo bajado sea un script bash, y si falla
  muestra instrucciones manuales + `arena-config` en vez de cortar con
  `curl: (22)`.
- **Dominios de Arena en `arena-config`**: se actualizaron a
  `https://api.preview.arena.ai/v1` (OpenAI/Codex) y
  `https://api.preview.arena.ai` (Anthropic/Claude Code).
- **Limpieza**: se eliminaron las definiciones duplicadas de `arena()` y
  `arena_config()` y el bloque `arena()` anidado dentro de `iniciar()`.
- **OmniRoute**: ahora se arranca con `PORT`/`OMNIROUTE_PORT` y
  `HOST=127.0.0.1` explícitos (antes solo se confiaba en el puerto por
  defecto). `asegurar_node` exige Node 22+ (OmniRoute ya no soporta Node 20).
- **FreeLLMAPI**: el paquete npm `freellmapi` es solo el CLI que configura
  agentes, no el servidor. `instalar freellmapi` ahora clona
  `tashfeenahmed/freellmapi` en `~/freellmapi`, instala dependencias,
  compila y genera `ENCRYPTION_KEY` en `.env`; `iniciar freellmapi` corre
  `node server/dist/index.js` en `127.0.0.1:3001`.
- **Diagnóstico de arranque**: `iniciar` espera hasta ~12 s y, si el puerto
  no responde, muestra las últimas líneas del log del gateway.
