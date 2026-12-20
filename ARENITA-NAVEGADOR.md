# Arenita: navegador liviano + Playwright, y compilar en GitHub Actions

Pedido de Lenner (2026-12-20): que los agentes no se queden sin navegador
(«este entorno no tiene Chromium ni Playwright»), con un navegador más
liviano, y trabajar sobre el fork compilando en GitHub Actions.

## La idea, sin humo

Arenita ya trae **dos** navegadores posibles, y conviene no mezclarlos:

1. **Navegador integrado (visible):** el WebView de Android, que ya es
   Chromium, con herramientas MCP para que el agente abra páginas, haga clic
   y lea. No hay que instalar nada. Es el que se usa para navegar a la vista.
   Ajuste liviano aplicado: renderer atado a su pestaña
   (`RENDERER_PRIORITY_BOUND`) y sin pre-dibujo fuera de pantalla, para que
   Android pueda matar una pestaña pesada sin tumbar la app ni gastar RAM.

2. **Chromium headless + Playwright (terminal):** para automatizar y probar
   páginas sin pantalla: capturas, formularios, verificar que una página
   carga. Aquí está el truco de peso:
   - **No** se instala el paquete `playwright` completo: descarga Chromium,
     Firefox y WebKit, cientos de MB, y en el teléfono no cabe ni hace falta.
   - Se instala solo **`playwright-core`** (la librería) con
     `PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1`, apuntando al **Chromium del
     sistema** del entorno Linux de Arenita (tur-repo en el entorno Termux,
     .deb de xtradeb en Ubuntu, igual que ya hace la app para el escritorio).

## Uso en la terminal de Arenita

```bash
bash scripts/arenita-browser.sh instalar   # Chromium + Node + playwright-core
bash scripts/arenita-browser.sh estado     # versiones y cuánto ocupa
bash scripts/arenita-browser.sh prueba     # abre página de prueba y guarda captura.png
bash scripts/arenita-browser.sh prueba https://example.com
bash scripts/arenita-browser.sh config     # cómo usarlo en tu código
```

Queda un proyecto chiquito en `~/arenita-browser`:

- `arenita-browser.mjs` — `abrirNavegador()` con banderas livianas para
  teléfono (`--no-sandbox`, `--disable-dev-shm-usage`, `--disable-gpu`),
  pantalla de teléfono 412×915 y modo ligero opcional
  (`ARENITA_BROWSER_LIGERO=1` no baja video/audio ni fuentes).
- `prueba.mjs` — abre una URL, lee el título y guarda la captura. Si la
  captura no sale, no se afirma que funciona: se muestra el error.

Los agentes ya reciben esta regla en su contexto integrado
(`GlobalContext`): navegar a la vista con el navegador de Arenita, y para
headless usar Chromium del sistema + playwright-core, nunca descargar los
tres navegadores.

Honesto: el script está verificado en sintaxis y en su modo `preparar`/
`estado` fuera del teléfono; la instalación real de Chromium por tur-repo y
la primera captura se confirman en el ZTE de Lenner, con el registro a la
vista si algo falla.

## Compilar en GitHub Actions (fork)

Workflow nuevo: `.github/workflows/arenita-build.yml`.

- Corre con **Run workflow** en la pestaña Actions del fork, y solo cuando
  se sube código a la rama `arenita`.
- Instala Java 21, Go del puente, Android SDK 37.2, build-tools 37 y
  NDK 27.1.12297006, trae los submódulos de Termux y compila
  `:app:assembleDebug -Pabi=arm64`.
- La APK sale como **artefacto** de la corrida, con nombre versionado
  terminado en `.apk` (`Arenita-v<versión>-<sha>.apk`) más su `.sha256`.
  Nunca llega como `.bin`.
- **Firma estable entre corridas:** la clave debug se guarda en la caché de
  Actions, así cada APK nueva se instala encima de la anterior y conserva
  el entorno Linux y los agentes. Si la caché se borra, la firma cambia y
  Android pide desinstalar una vez. Una APK compilada en otra computadora
  tiene otra firma: pasar de esa a la de Actions también puede pedir
  desinstalar una vez.
- Para firma definitiva: guardar un keystore como secreto
  `RELEASE_KEYSTORE_BASE64` del fork, como hace el workflow de release de
  AntiGem. Eso lo hace Lenner en su GitHub; ninguna clave va en el chat.

### Lo que falta para que corra

El fork todavía **no existe** en la cuenta `lennersanchez45-web`
(verificado el 2026-12-20: solo están `ALTEPETL-505`,
`agente-whatsapp-web` y la página personal). La app de Muse no tiene
permiso para crearlo. Pasos de Lenner, un toque cada uno:

1. Abrir https://github.com/antigem/antigem/fork y tocar **Create fork**.
2. Seleccionar ese repo en la instalación de la app de Muse en GitHub,
   para que Muse pueda subir la rama `arenita`.
3. En el fork, pestaña **Actions** → **Arenita APK (GitHub Actions)** →
   **Run workflow**. Al terminar, descargar el artefacto `.apk`.

Sin el paso 1 no hay dónde compilar en Actions; el trabajo local de la
rama `arenita` ya trae el workflow listo para subir tal cual.
