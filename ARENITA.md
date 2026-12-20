# Arenita

Fork de [AntiGem](https://github.com/antigem/antigem) (GPL-3.0) a nuestro estilo, para Lenner.
Se trabaja local en esta computadora; el fork en GitHub lo crea Lenner con un toque y luego se
selecciona el repo en la app de Muse para subir el trabajo.

## Qué es diferente de AntiGem

- **Nombre e identidad propios:** Arenita, paquete `ai.arenita` (se instala al lado de AntiGem
  oficial, sin pisarlo ni perder su entorno de 1.9 GB), icono y splash propios: dunita dorada
  con pluma turquesa de guardabarranco sobre verde azulado profundo del lago.
- **Una sola mascota, la nuestra:** se quitaron las 8 mascotas dibujadas de AntiGem
  (Gemmy, Kitsu, Frost, Beep, Mochi, Cinder, Mist, Lotl) y su código de dibujo.
  La única mascota dibujada es **Arenita** (`PetArenita.kt`): dunita dorada, pluma turquesa,
  bufanda color lago, movimiento estrella "Remolino de arena", rosquilla de maíz y 4 colores
  (Arena, Lago, Volcán, Noche). Las mascotas de imagen que el usuario importe siguen funcionando.
- **Color propio por defecto:** acento turquesa Arenita (`Accent.ARENITA`, #0FA3A3) con
  superficies teñidas, en claro y oscuro. Se puede cambiar en Ajustes → Apariencia.
- **Español por defecto:** paquete de español de la comunidad `antigem_languages`
  (autor Haggy Tlahuisca, GPL-3.0, hash verificado) embebido en `assets/i18n/es.json`,
  con los textos propios de Arenita. La app arranca en español y los agentes responden
  en español por defecto. El 2026-12-20 se tradujeron los 486 textos que faltaban: ya no
  queda ningún texto traducible en inglés. Solo quedan en inglés los 63 textos de
  seguridad protegidos (`ProtectedTexts`: pantallas de aprobación/permisos), que la app
  mantiene en inglés a propósito para que ninguna traducción pueda cambiar un «Deny»
  por un «Allow».
- **Textos internos con nombre propio (2026-12-20, sí de Lenner):** los textos de la
  app en español e inglés que se referían a la propia app ahora dicen «Arenita»
  (p. ej. «Bienvenido a Arenita», «¿Salir de Arenita?»), incluidos títulos visibles
  en código (notificaciones, widget, selector de archivos «Arenita»/«Arenita Ubuntu»,
  servicio de accesibilidad «Arenita Android Automation», accesos «Arenita script» y
  «Arenita Space Manager»). Se dejaron intactas las referencias externas reales:
  carpeta Descargas/AntiGem, repositorios y plugins de AntiGem (incl. Custom AntiGem
  Plugin), AntiGem Pets, AntiGem en VS Code/PC, aprobación de acceso en GitHub/GitLab,
  donaciones y apoyo al proyecto AntiGem, versión estable/alpha de AntiGem, paquetes
  de idioma de AntiGem, builds compañeras de AntiGem (Termux:API/Termux:X11), Ubuntu
  precompilada de AntiGem, nombres de archivo/formato y el certificado de red
  «AntiGem Network Interceptor» que genera el motor. Los hashes `sources` del español
  se actualizaron para los textos cuyo inglés cambió.
- **Agentes igual que AntiGem:** Antigravity, Claude Code, OpenCode, Codex y DeepSeek Harness,
  con el mismo entorno Linux local (bootstrap Termux reubicado a `ai.arenita`, sin root).

## Compilar (cuando Lenner lo pida)

Requisitos: JDK 21, Android SDK API 37.2, build-tools 37, NDK 27.1.12297006, Go 1.26.12+,
submódulos inicializados. Todo queda en `~/workspace/tools/` de la computadora de Muse.

```bash
scripts/build-arenita.sh          # APK debug arm64 -> Arenita-v<version>.apk en your_files
```

La primera compilación descarga Gradle 9.6.1 y dependencias; puede tardar. No se compila
sin la orden de Lenner (regla del repo en AGENTS.md).

## Licencia

GPL-3.0, igual que AntiGem. Si Arenita se distribuye, hay que dar crédito a AntiGem y
publicar el código fuente de los cambios.
- **Modelos gratis (FreeLLMAPI + OmniRoute):** gateways locales compatibles
  OpenAI/Anthropic que agrupan cuotas gratis de las cuentas de Lenner y
  alimentan a OpenCode/Claude Code/Codex como proveedor personalizado
  (`127.0.0.1:3001/v1` y `127.0.0.1:20128/v1`). Antigravity no acepta
  endpoint personalizado. Análisis e instalación: `ARENITA-GATEWAYS.md` y
  `scripts/arenita-gateways.sh`.
- **Navegador liviano + Playwright (2026-12-20):** navegador integrado
  (WebView/Chromium) con renderer atado a su pestaña y sin pre-dibujo fuera
  de pantalla; para headless, `scripts/arenita-browser.sh` instala Chromium
  del sistema + solo `playwright-core` (sin descargar los 3 navegadores de
  Playwright) y deja `~/arenita-browser` con helper y prueba con captura.
  Los agentes reciben la regla en su contexto. Detalle: `ARENITA-NAVEGADOR.md`.
- **Compilar en GitHub Actions:** `.github/workflows/arenita-build.yml`
  compila la APK arm64 en el fork (Run workflow o push a `arenita`), la sube
  como artefacto `Arenita-v<versión>-<sha>.apk` con `.sha256` y guarda la
  clave debug en caché para actualizar encima sin desinstalar. Falta que
  Lenner cree el fork (un toque) y lo seleccione en la app de Muse.
