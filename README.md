<div align="center">

# 🏖️ Arenita

**Tu entorno Linux y tus agentes de IA, en el teléfono. En español.**

Arenita es la versión propia de Lenner sobre [AntiGem](https://github.com/antigem/antigem):
los mismos agentes y el mismo entorno Linux local sin root, pero con identidad,
mascota, color e idioma propios, y extras pensados para trabajar desde un
teléfono Android sin computadora.

[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://developer.android.com/jetpack/compose)
[![Go](https://img.shields.io/badge/Puente-Go-00ADD8?style=flat-square&logo=go&logoColor=white)](https://go.dev)
[![Licencia](https://img.shields.io/badge/Licencia-GPLv3-blue?style=flat-square)](LICENSE)
[![Fork](https://img.shields.io/badge/Fork-lennersanchez45--web%2Fantigem-0FA3A3?style=flat-square&logo=github&logoColor=white)](https://github.com/lennersanchez45-web/antigem/tree/arenita)

[Rama Arenita](https://github.com/lennersanchez45-web/antigem/tree/arenita) ·
[AntiGem original](https://github.com/antigem/antigem) ·
[Documentación de AntiGem](https://antigem.github.io/docs/) ·
[Detalle de cambios](ARENITA.md)

</div>

---

## ¿Qué es Arenita?

Una app Android completa para programar y trabajar con agentes de IA desde el
teléfono: chat con agentes, terminal Linux real, editor de código, navegador
que el agente puede controlar y herramientas MCP, todo en una sola app.

Lo importante no es mostrar una PC completa: es el **entorno Linux local** y
los **agentes** funcionando en el teléfono, sin root y sin computadora.

## ✨ Lo nuevo de Arenita

Esto es lo que Arenita trae de propio frente a AntiGem:

- **Identidad propia.** Nombre **Arenita**, icono y splash propios: una dunita
  dorada con pluma turquesa de guardabarranco sobre verde azulado profundo del
  lago. Se instala **al lado** de AntiGem oficial, sin pisarlo ni perder su
  entorno ya instalado.
- **Una sola mascota: la nuestra.** Se quitaron las 8 mascotas dibujadas de
  AntiGem (Gemmy, Kitsu, Frost, Beep, Mochi, Cinder, Mist y Lotl) y su código
  de dibujo. La única mascota dibujada es **Arenita**: dunita dorada, pluma
  turquesa, bufanda color lago, movimiento estrella «Remolino de arena» con
  granitos dorados y turquesa, rosquilla de maíz de premio, frases propias en
  español y 4 colores (Arena, Lago, Volcán y Noche). Saluda, baila, reacciona
  al agente y flota sobre otras apps. Las mascotas de imagen que importés
  siguen funcionando.
- **Color propio.** Acento turquesa Arenita (`#0FA3A3`) por defecto, con
  superficies teñidas en tema claro y oscuro. Se cambia en
  Ajustes → Apariencia.
- **Español por defecto, completo.** La app arranca en español y los agentes
  responden en español. Se tradujeron todos los textos que faltaban: no queda
  ningún texto traducible en inglés. Solo quedan en inglés los textos de las
  pantallas de seguridad (aprobaciones y permisos), a propósito, para que
  ninguna traducción pueda cambiar un «Deny» por un «Allow».
- **Textos internos con nombre propio.** Todo lo que la app dice de sí misma
  dice «Arenita» («Bienvenido a Arenita», «¿Salir de Arenita?»…), incluidos
  notificaciones, widget, selector de archivos y servicio de accesibilidad.
  Las referencias externas reales a AntiGem (sus repos, plugins y comunidad)
  se dejaron intactas y con crédito.
- **Modelos gratis con FreeLLMAPI + OmniRoute.** Gateways locales compatibles
  con OpenAI/Anthropic que agrupan las cuotas gratis de tus propias cuentas
  (Groq, Gemini, OpenRouter…) tras un solo endpoint, y cambian solos de
  proveedor cuando uno se queda sin cuota. Se conectan como proveedor
  personalizado en OpenCode, Claude Code y Codex. Análisis honesto e
  instalación: [ARENITA-GATEWAYS.md](ARENITA-GATEWAYS.md) y
  `scripts/arenita-gateways.sh`.
- **Navegador liviano + Playwright.** Navegador integrado (Chromium/WebView)
  con ajuste liviano para gastar menos RAM, y para automatizar sin pantalla:
  Chromium del sistema + solo `playwright-core`, sin descargar los tres
  navegadores de Playwright que pesan cientos de MB. Detalle:
  [ARENITA-NAVEGADOR.md](ARENITA-NAVEGADOR.md) y `scripts/arenita-browser.sh`.
- **Compilación en GitHub Actions.** Workflow propio que compila la APK arm64
  en el fork y la deja como artefacto `Arenita-v<versión>-<sha>.apk` con su
  `.sha256`, con firma estable para actualizar encima sin desinstalar.

## 🤖 Los agentes

Los mismos de AntiGem, cada uno es el CLI real de su creador corriendo en el
entorno Linux de la app. La app lee su salida estructurada, así respuestas,
aprobaciones, preguntas, subagentes y diffs salen como chat de verdad, no
como texto de terminal. Se activan en Ajustes → Agentes y se instalan e
inician sesión con un toque desde la app.

| Agente | En corto |
| :--- | :--- |
| **Antigravity** | El CLI `agy` de Google con tu cuenta: modelos Gemini y Claude según tu plan, cuotas en vivo y agentes en la nube. |
| **Claude Code** | El CLI `claude` de Anthropic: tu plan de Claude o cuenta Console, u otros proveedores con tu clave. |
| **OpenCode** | Agente de código abierto: más de 200 proveedores, modelos locales y modelos gratis. Aquí entran FreeLLMAPI/OmniRoute como proveedor personalizado. |
| **Codex** | El CLI `codex` de OpenAI con tu cuenta de ChatGPT: modo plan, revisión y mensajes en cola. |
| **DeepSeek Harness** | El `dsh` de DeepSeek: proveedores integrados o tu propio endpoint compatible. |

> Antigravity es el hub cerrado de Google y no acepta endpoint personalizado:
> sigue con tu cuenta. Los gateways de modelos gratis alimentan a OpenCode,
> Claude Code y Codex.

## 🐧 El entorno Linux

- Bootstrap de Termux reubicado al paquete propio de la app, **sin root y sin
  proot**: los paquetes se reescriben para su ruta y corren a velocidad nativa.
- Terminal real con `pkg`, Python, Node, Git y Go.
- Editor de código táctil con pestañas, resaltado, diffs y Git
  (commit, pull, push, inicio de sesión en GitHub/GitLab).
- Navegador integrado para previsualizar lo que el agente construye y dejar
  que navegue, haga clic y lea páginas.
- Escritorio Linux XFCE/LXQt por Termux:X11 y Ubuntu chroot con root, como
  extras opcionales. No son el centro: el centro es el entorno y los agentes.
- Checkpoints: copia oculta del proyecto antes de cada mensaje, para
  deshacer lo que un agente hizo.

## 🧰 Y además, heredado de AntiGem

- Chat con respuestas en vivo, tarjetas de herramientas con diffs,
  aprobaciones, modo plan, subagentes, imágenes, costos y comandos slash.
- Jarvis por voz, Teams (miembros de IA con rol y memoria), contexto global y
  memoria compartida entre agentes.
- Servidores MCP integrados de un toque: navegador, terminal, teléfono,
  notas, temas y más.
- Plugins y skills desde ZIP o GitHub ([Plugin SDK](extension_docs/README.md)),
  mini apps, automatización Android e interceptor de red.
- Temas claro/oscuro y personalizados, chat flotante, widgets de inicio,
  Private Space para claves, notas y archivos.
- Connect to PC y modo servidor para usar agentes de una PC o un VPS.
- Sin anuncios y sin rastreo.

La guía completa de cada función está en la
[documentación de AntiGem](https://antigem.github.io/docs/).

## 📱 Estado actual

- Rama de trabajo: **`arenita`** en el fork
  [lennersanchez45-web/antigem](https://github.com/lennersanchez45-web/antigem/tree/arenita).
- Primera APK de Arenita compilada y verificada localmente
  (`Arenita-v3.0.0-beta.1.apk`, arm64). Falta la prueba completa en el teléfono
  real: permisos, instalación del entorno Linux, agentes y chat.
- La compilación automática en GitHub Actions queda lista en cuanto el
  workflow entre al fork; la APK sale como artefacto terminado en `.apk`.
- FreeLLMAPI/OmniRoute y Chromium + Playwright están integrados por script;
  su instalación real se confirma en el teléfono, con registro a la vista si
  algo falla. Ninguno de los dos gateways regala tokens: usan las cuotas
  gratis de tus cuentas.

## 🔨 Compilar

Requisitos: JDK 21, Android SDK API 37.2, build-tools 37,
NDK 27.1.12297006, Go 1.26.12+ y los submódulos de Termux.

```bash
git clone https://github.com/lennersanchez45-web/antigem.git
cd antigem
git checkout arenita
git submodule update --init --depth 1 termux-am termux-terminal-emulator

# APK debug arm64 de Arenita
scripts/build-arenita.sh
```

La APK queda con nombre versionado terminado en `.apk`. La primera
compilación descarga Gradle y dependencias, así que tarda.

En GitHub Actions: pestaña **Actions** del fork →
**Arenita APK (GitHub Actions)** → **Run workflow**, o subir código a la rama
`arenita`. La APK se descarga de los artefactos de la corrida.

## 🗂️ Estructura

- `app/` — la app Android (Kotlin/Jetpack Compose): onboarding, chat, editor,
  terminal, navegador, ajustes y agentes.
- `agy_ide_bridge/` — puente local en Go que arranca y supervisa cada agente.
- `pet-engine/` — motor de mascota; aquí vive Arenita.
- `scripts/arenita-gateways.sh` — instalar y conectar FreeLLMAPI/OmniRoute.
- `scripts/arenita-browser.sh` — Chromium liviano + playwright-core.
- `scripts/build-arenita.sh` — compilar la APK de Arenita.
- `ARENITA.md` · `ARENITA-GATEWAYS.md` · `ARENITA-NAVEGADOR.md` — detalle de
  los cambios propios, los gateways y el navegador.

## 🙏 Créditos y licencia

Arenita es un fork de [AntiGem](https://github.com/antigem/antigem), creado
por Santosh Kurmi y su comunidad. El español parte del paquete comunitario
[antigem_languages](https://github.com/antigem/antigem_languages). FreeLLMAPI
y OmniRoute son proyectos MIT de sus autores y se usan como programas
instalados, sin copiar su código.

Licencia **GPL-3.0**, igual que AntiGem: si Arenita se distribuye, hay que dar
crédito a AntiGem y publicar el código fuente de los cambios. Ver
[LICENSE](LICENSE).

## ⚠️ Aviso

Arenita es un proyecto independiente. No está afiliado ni respaldado por
Google, Anthropic, OpenAI, OpenCode, DeepSeek ni ningún otro proveedor.
Antigravity, Claude, Claude Code, Codex y DeepSeek son marcas de sus dueños y
se nombran solo para decir con qué herramientas trabaja la app. Cada agente se
instala desde su fuente oficial y se inicia sesión con su propio login; el
uso de cada cuenta se rige por los términos de su proveedor.

Software libre, tal cual, sin garantía, como dice la licencia.
