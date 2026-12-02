# CASTV: PENDIENTES (puntos a cambiar en la app) · 2 dic 2026 · v768

Archivo hermano del `CHANGELOG.md`. Lleva versión como los otros dos (`PENDIENTES_v<N>.md` en Download, `PENDIENTES.md` en el repo). La IA lo lee al retomar, junto con el changelog, y sabe qué falta. Nada de esto se hace sin el «Dale» de Ariel (salvo «quiero todo», R2b). Antes de proponer algo, buscarlo en `HISTORIAL` y en el código (R13).

Estados: 🧪 entregado, sin probar · ⬜ por hacer · ⏳ en pausa · ⛔ descartado.

## 1. Por probar (🧪)
- **COMPAT-TV-1d:** `COMPAT-TV-1d.patch` (`MediaServer.kt`). Arregla el error de compilación de 1c (una línea mal puesta en el parche, 2 dic). Probar igual que COMPAT-TV-1c: build en verde y, en la TV del amigo, `/log` con «LIVE3 flujo en vivo» y la TV reproduciendo; en casa con la Hisense todo igual.
- **COMPAT-TV-1c:** `COMPAT-TV-1c.patch` (`MediaServer.kt`, `TvController.kt`, `TvProfile.kt`). En el perfil «rápido» el canal sale como flujo en vivo de verdad (sin 2 GB falsos ni Range, `OP=00`), porque la TCL se ponía a buscar de 250 en 250 MB y nunca reproducía. Probar en la TV del amigo: `/log` con «LIVE3 flujo en vivo» y la TV que pasa de cargar a reproducir; en casa con la Hisense todo igual («clasico»). Si falla, pasar el `/log`.
- **COMPAT-TV-1b:** `COMPAT-TV-1b.patch` (`TvProfile.kt` nuevo, `MediaServer.kt`). Perfiles por TV: la Hisense de casa queda igual («clásico»); las demás («rápido») reciben respuesta al instante y relleno desde 1 s. Probar en casa (canal, video, cambiar de canal: `/log` dice «perfil de TV: clasico») y en la TV del amigo («rapido»: ya no corta ni sale el aviso de inactividad). Si falla, pasar el `/log`.
- **COMPAT-TV-1a:** `COMPAT-TV-1a.patch` (`TvController.kt`). Las TCL del amigo no traen ruta en el `Location` del SSDP y la app las descartaba; ahora la ruta es opcional. Probar en su casa: Modo TV debe listar «Sala familiar» y «Centro»; mandar video o canal, pausa y adelantar. Si falla, pasar el `/log`.
- **PULIDO-TEXTOS-1a:** botones táctiles a 48 dp en `player_bar.xml` e `item_file.xml`. Subido a `main` (commit `6c196ce`, sin etiqueta). Probar: mini reproductor y listas (⋮, ＋, favorito, −10/+10, silencio, mezclar, anterior, detener, siguiente).
- **PULIDO-TEXTOS-1b:** textos pequeños de Canales (`M3uActivity.kt`: 9f y 10f a 11f) y filas de grupo (`item_group.xml`: 17sp a 16sp). Subido a `main` (commit `17c190b`, build en verde). Probar: Canales y filas de grupo; si algo se corta, volver a 10f.
- **PULIDO-TEXTOS-1c:** «⋮» de los videos en cuadrícula (`item_video_grid.xml`: 36 a 48 dp, relleno 14 dp). `PULIDO-TEXTOS-1c.patch`. Probar: cuadrícula de videos, tocar el ⋮ de varios.
- **PULIDO-PRO-1a:** `pulidopro1.patch`. `vlc_muted` claro `#475569` (contraste), botón mezclar 48 dp a 56 dp del borde (menos tapa el nombre) y, en Canales, 👁 y 📤 con ancho justo. Probar: subtítulos en tema claro, botón mezclar en Música, fila de acciones de Canales.
- **PULIDO-PRO-1b:** `pulidopro2.patch`. Editor de video con etiquetas a 13 sp, iconos 26 dp y «Voltear ↔/↕» en una línea; buscador de Unir/Convertir sin cortarse; `vlc_muted` oscuro `#A3AFBB`. Probar: Editor de video, Taller › Unir y Convertir, tema oscuro.
- Con el «ya funciona» de Ariel: pasar 1a, 1b, 1c, PULIDO-PRO-1a, 1b, 1c y 1d a `HISTORIAL` y proponer la etiqueta `v3.68` (comprobar antes con `git ls-remote`, R12; la última publicada es `v3.67`).

- **PULIDO-PRO-1c:** `pulidopro3.patch`. Botones de todos los diálogos: 48 dp, más aire y color de acento (un solo estilo en `styles.xml`). Probar: abrir varios diálogos en tema claro y oscuro; si algo se corta, pasar captura.
- **PULIDO-PRO-1d:** `pulidopro4.patch`. Botón mezclar a 108 dp del borde para no tapar el ＋ de la fila. Probar: Videos con el botón visible, tocar ＋ y ⋮.
- `MainActivity.kt` 4362 (`textSize = 19f`) = letra de canción, a propósito; no tocar.

## 2. PULIDO-TEXTOS-1: lo que queda (⬜)
- **1c · colores fijos:** unos 64 colores puestos en código Kotlin fuera de los temas. Solo con capturas y respetando R14 (la transparencia de paneles es el estilo de Ariel, no se toca).
- **Tamaños de texto:** quedan 12 tamaños (casi todos entre 11 y 16 sp). NO unificar 13, 14, 15 y 16 sin capturas (unos 120 sitios). Sin ver todavía: `MainActivity.kt` línea 4362 (`textSize = 19f`). Dejados a propósito: `ImageTools.kt` 100f (medida de `Paint`), `MainActivity.kt` 34f (burbuja del índice A–Z), `widget_castv_big.xml` 17sp y el `setTextSize(... v * k)` de `ThemeEditorActivity.kt`.
- **Botones pequeños:** ✅ revisados (2 dic): solo faltaba `item_video_grid.xml` (1c). Dejados: `eqBars` (decoración) y chip `tvFilter` 32 dp (solo si Ariel lo pide).
- **Diálogos y avisos:** unos 280 `AlertDialog.Builder` (no Material) y 174 `Toast` (solo 3 `Snackbar`). Cambiarlos solo si Ariel lo pide con capturas.
- **Idioma:** `strings.xml` tiene solo 7 textos; para un idioma elegible en Ajustes habrá que mover textos del código al XML.

## 2b. PULIDO-PRO-1: lo que falta (⬜)
- ~~Botones de diálogos~~ → hecho como **PULIDO-PRO-1c** (ver §1). Flecha del mini reproductor: `ic_expand` es un chevron normal; esperar a que Ariel diga cuál es.

## 3. Pulido que solo se hace con captura o con «Dale» expreso (⬜)
Dejado a propósito por R14 y R13: chips de la cabecera de Canales, ánimos y chips de grupo; botones de diálogo con emoji («Xtream», «Desde otro dispositivo (QR)», «Enviar esta lista…»); las 3 pantallas de bienvenida; chips de la barra del reproductor de video y sus mensajes en pantalla; avisos (toasts) con emoji.
- **PULIDO-DIALOGOS-1 (resto):** solo «Grabar a una hora…» (`M3uActivity.kt`) puede seguir con el color estándar de Android.

## 4. Otras ideas anotadas (⬜)
- **Orientación horizontal:** ✅ video revisado (2 dic): todo se ve bien y hace scroll; solo se corrigió el botón mezclar (1d). Tableta sin ver.
- **Revisión del código (2 dic):** archivos enormes (`MainActivity.kt` 8.438 líneas, `M3uActivity.kt` 3.363, `VideoPlayerActivity.kt` 2.460, `SettingsActivity.kt` 2.358). Dividir poco a poco solo si Ariel lo pide. Los `InterruptedException` tragados en `MediaServer.kt` serían otro ítem. Los `catch` vacíos de `Xtream.kt`, `Backup.kt` y `Logos.kt` se dejan a propósito.

## 5. En pausa o descartado (no tocar)
- **Clave al azar en las URL de la TV:** sin hacer (RED-1 ya filtra por dirección). No tocar sin que Ariel lo pida.
- ⛔ Ver «Descartado» del changelog: Android Auto y Android TV, libvlc y ffmpeg, subtítulos con IA (cerrado), catch-up, Chromecast y AirPlay, DRM.

## 6. Reglas que no se olvidan
- **R14:** la transparencia de paneles y diálogos es a propósito. No subir opacidad ni poner fondos sólidos.
- **R15:** todo lo de TV pasa por `TvController` y listas; cualquier protocolo o TV nuevo debe registrar su IP con `NetGuard.noteTv` antes de mandar una URL.
- **R2b:** «quiero todo» = todo lo pendiente, sin pedir «Dale».
- **R4:** no hay compilador de Kotlin aquí; el build de GitHub es la prueba (si falla, pasar el log con `e: file:`).
- **R8:** cada entrega lleva `CHANGELOG_v<N>.md`, `HISTORIAL_v<N>.md` (mismo número) y la línea B+C.

## 7. Cómo retomar
Ariel pasa `CHANGELOG_v<N>.md`, `HISTORIAL_v<N>.md` y `PENDIENTES_v<N>.md` (mismo número). La IA pide `cd ~/castv-nuevo/castv-fresh && git log --oneline -5` y deben verse «PULIDO-TEXTOS-1a» y, si ya se subió, «PULIDO-TEXTOS-1b».
