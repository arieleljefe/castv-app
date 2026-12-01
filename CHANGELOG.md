# CASTV: CHANGELOG (cerebro) · v705

**Para retomar: Ariel pasa SOLO este archivo.** La IA lo lee completo y sigue sin preguntar datos fijos.
Archivos hermanos (solo si hacen falta): `HISTORIAL.md` (lo ya ✅), `CHANGELOG_ARCHIVO.md` (bullets viejos del 24 al 28 nov), `MAPA.md` (arquitectura del código, se crea cuando Ariel pase el código).

Estados: ✅ confirmado por Ariel · 🧪 entregado/pendiente de probar · ⏳ en pausa · ⬜ por hacer · ❌ falló · ⛔ descartado.

---

## 1. ENTORNO FIJO (la IA usa esto tal cual, nunca lo pregunta)

| Dato | Valor |
|---|---|
| Usuario GitHub | `arieleljefe` |
| Repo | `castv-app` (rama `main`) → https://github.com/arieleljefe/castv-app |
| Visibilidad del repo | **Público** (Ariel, 23 nov). La API de Releases se puede leer sin token |
| Carpeta local del repo (Termux) | `~/castv-nuevo/castv-fresh` |
| Código Kotlin | `app/src/main/java/com/castv/app/` |
| Layouts / drawables / values | `app/src/main/res/layout/`, `res/drawable/`, `res/values/` |
| Manifest / Gradle | `app/src/main/AndroidManifest.xml`, `app/build.gradle` |
| Workflow | `.github/workflows/build.yml` (compila `assembleRelease` firmado; etiqueta `v*` publica APK; paso de pruebas TESTS-1 antes de compilar) |
| **Carpeta de intercambio (Download del móvil)** | `~/storage/downloads/` |
| Teléfono | Android + Termux · **la IP cambia** (DHCP + MAC aleatoria; el 24 nov era `192.168.100.20`, antes `.43`). La app la detecta sola; verla en Ajustes › Emisión al TV › «IP del teléfono». Nunca dar una IP fija por sentada |
| App | puerto `8001` (rango 8000–8010) · log: `http://<IP del teléfono>:<puerto>/log` (el 26 nov el puerto era `8000`; probar 8000-8010) (`?clear` para limpiar) |
| TV | Hisense HL1 (JVC en pantalla, Vidaa) · IP `192.168.100.14` · código de servicio `VA0250UD1`, software `V0100.06.13J.N0711` (Ariel, 24 nov) · DLNA/UPnP puerto `38400` (solo MediaRenderer; XML en `/MediaServer/rendererdevicedesc.xml`). **Ignora `SetMute`: el silencio es `SetVolume 0`**; `GetVolume` da 0 hasta el primer `SetVolume` |
| Punto seguro | etiqueta `v2.1-estable` / commit `d7010ac` |
| Idioma | Español. Respuestas cortas (Ariel usa el móvil). |

**Reversión:** `git log --oneline -15` → `git revert HASH` → `git push origin main`.

---

## 2. PLANTILLAS DE TERMUX (SIEMPRE ESTAS, UNA SOLA LÍNEA, copiar y pegar)

Nunca cambiar la forma; solo sustituir lo que está en `<…>`.

**A. Pedir archivos de código** (la IA lista TODOS los que necesita para llegar al parche, en un solo pedido; ver regla R5):
```
cd ~/castv-nuevo/castv-fresh && cp app/src/main/java/com/castv/app/<A>.kt ~/storage/downloads/<A>_actual.kt && cp app/src/main/java/com/castv/app/<B>.kt ~/storage/downloads/<B>_actual.kt && ls -l ~/storage/downloads/*_actual.*
```
(Para manifest/layout/gradle usar su ruta de la tabla; el nombre destino siempre `<nombre>_actual.<ext>`.)

**B. Aplicar un parche y subirlo:**
```
cd ~/castv-nuevo/castv-fresh && git apply --check ~/storage/downloads/<parche>.patch && git apply ~/storage/downloads/<parche>.patch && git status --short && git add -A && git commit -m "<ID> <resumen>" && git push origin main
```

**B+C. Parche y changelog de golpe (LA QUE SE ENTREGA por defecto cuando hay parche; una sola línea, dos commits, un solo push):**
```
cd ~/castv-nuevo/castv-fresh && git apply --check ~/storage/downloads/<parche>.patch && git apply ~/storage/downloads/<parche>.patch && git add -A && git commit -m "<ID> <resumen>" && cp ~/storage/downloads/CHANGELOG_v<N>.md CHANGELOG.md && cp ~/storage/downloads/HISTORIAL_v<N>.md HISTORIAL.md && git add CHANGELOG.md HISTORIAL.md && git commit -m "Changelog <ID> (<resumen>)" && git push origin main && git status --short
```
(B y C sueltas se usan solo cuando hay parche sin changelog o changelog sin parche.)

**C. Subir changelog (en Download viene con versión: `CHANGELOG_v<N>.md` y `HISTORIAL_v<N>.md`, con el mismo número (el del título); en el repo se guardan siempre como `CHANGELOG.md` y `HISTORIAL.md`):**
```
cd ~/castv-nuevo/castv-fresh && git ls-files | grep -x CHANGELOG.md && cp ~/storage/downloads/CHANGELOG_v<N>.md CHANGELOG.md && cp ~/storage/downloads/HISTORIAL_v<N>.md HISTORIAL.md && git add CHANGELOG.md HISTORIAL.md && git commit -m "Changelog <ID> (<resumen>)" && git push origin main
```
(La primera vez, si `git ls-files` no lo encuentra, quitar solo el tramo `git ls-files | grep -x CHANGELOG.md &&` y avisar.)

**D. Empaquetar todo el código (solo si hace falta ver mucho):**
```
cd ~/castv-nuevo/castv-fresh && git archive --format=zip -o ~/storage/downloads/castv-src.zip HEAD && ls -l ~/storage/downloads/castv-src.zip
```

**E. Limpiar archivos de prueba de Download (opcional, al cerrar un parche):**
```
rm -f ~/storage/downloads/*_actual.*
```

---

## 3. REGLAS PARA LA IA (obligatorias)

- **R1 Cero rupturas:** cambios aditivos y verificados contra nombres reales del código; revisar que cualquier acción `ACT_*` nueva se registre en el `IntentFilter` de `MainActivity`.
- **R2b (Ariel, 28 nov: «cuando digo que quiero todo es totalmente todo, está de más decirte DALE»):** «quiero todo» = todo lo pendiente, sin pedir «Dale» ni confirmar; se entrega en parches encadenados y se avisan los límites técnicos. Lo que falte por falta de archivos se pide con UNA línea (R5).
- **R2 Detalle antes del código:** primero el plan en 🧪 (qué cambia, archivos, cómo probar, riesgos) y esperar el "Dale" de Ariel. Excepción: si Ariel pide "todo de golpe", se entrega en parches encadenados, un commit por parche.
- **R3 Nunca marcar ✅ sin el "ya funciona" de Ariel** (build en verde + prueba en el teléfono).
- **R4 Un cambio a la vez**, parches `.patch` sin incluir el changelog; se verifican con `git apply --check` antes de entregar. Aquí no hay compilador de Kotlin: decirlo y pedir el mensaje de GitHub Actions si falla.
- **R5 Pedir archivos de una sola vez:** al empezar un objetivo, la IA decide TODOS los archivos que necesitará hasta el parche final (código, manifest, layouts, gradle, ruta de recursos) y los pide en UNA línea con la plantilla A. Si más tarde necesita otro, lo dice una vez con una línea nueva. Nunca pedir capturas ni "pásame la conversación"; Ariel solo sube archivos.
- **R6 Todo en Download:** cualquier archivo que Ariel deba subir o bajar (código, `.patch`, changelog, recursos) vive en `~/storage/downloads/`. La app NO guarda nada ahí (el modelo de Whisper se queda en carpeta interna), salvo el MP3 que Ariel pide convertir (VIDEO-MP3-1, MediaStore › Descargas).
- **R7 VLC solo como inspiración (GPL):** no copiar código, iconos, textos largos, nombre ni logo. Todo propio.
- **R8 Mantenimiento del changelog:** en cada respuesta que cambie algo, entregar `CHANGELOG_v<N>.md` (el título sube de versión en cada entrega) y `HISTORIAL_v<N>.md` con el MISMO número (siempre se entregan los dos juntos) ya actualizados como archivos, más las líneas A/B/C que correspondan (si hay parche y changelog, UNA sola línea B+C). Al pasar a ✅: mover a `HISTORIAL.md` como UNA línea y borrar de la sección 4. **Ariel (27 nov): SIEMPRE con cada parche, sin excepción: `CHANGELOG_v<N>.md` + `HISTORIAL_v<N>.md` + la línea B+C (aunque el parche sea pequeño y no haya «ya funciona»).** El archivo lleva la versión en el nombre, pero no se crean notas por versión dentro del texto.
- **R9 Seguridad:** nunca guardar claves/certificados dentro del repo; no extraer ni copiar archivos de apps de terceros.
- **R10 Tono:** corto, directo, sin repetir lo ya dicho. Primero el resultado y el siguiente paso.

- **R11 Termux en el móvil:** comandos cortos; si una línea es muy larga el pegado se corta (queda un `>` esperando): partirla en 2 pasos (definir función, luego usarla) y recordar `CTRL`+`c` para salir. Las pruebas imprimen en pantalla (captura) o guardan en Download; Ariel NO borra Download hasta que la IA lo diga. Parche + changelog + historial = UNA sola línea (B+C), con `CHANGELOG_v<N>.md` y `HISTORIAL_v<N>.md` del mismo número.

- **R12 Versiones:** las etiquetas SÍ se proponen, pero agrupadas: no una por cada cambio pequeño, sino cuando se junta un lote de cambios (o al cerrar un objetivo) para instalarlos todos de una vez (aclaración de Ariel, 24 nov). La IA lo propone al terminar el lote, con la línea `git tag v<N> && git push origin v<N>` (para saber la mayor publicada: `git ls-remote --tags origin | awk '{print $2}' | sed 's#refs/tags/##' | grep -v '\^{}' | grep '^v' | sort -V | tail -3`; no sirve `| sort -V` a secas: ordena por el hash), solo con el build de `main` en verde; entre lotes, los parches van a `main` sin etiqueta.

- **R13 Comprobar antes de proponer (Ariel, 28 nov: «me propones cosas que ya se hicieron»):** antes de proponer, listar o dar por pendiente CUALQUIER idea, buscarla en `HISTORIAL` (por ID y por palabras) y en el código (`grep`) y consultar la lista «✅ YA EXISTE · NO PROPONER» de la sección 4. Si existe, no se propone: se dice «ya existe (ID)». Las notas viejas del changelog (⬜ «idea», «plan», «sin Dale») pueden estar superadas: no se fían. Cuando algo nuevo quede hecho o se compruebe que ya existía, se añade a esa lista en la misma entrega. Error repetido el 28 nov: CORTAR-1, colecciones de canales, «Ver más tarde», primer arranque guiado y Canales «cargado».

- **R14 Estilo de Ariel (30 nov: «el tono transparente es por mi personalización de temas, es mi estilo»):** la transparencia de paneles, diálogos y hoja «Más» sobre la imagen de fondo es a propósito (Ajustes › Interfaz › «Transparencia de paneles» y editor de temas). NUNCA subir la opacidad, añadir fondos sólidos ni «arreglar» la translucidez sin que Ariel lo pida; los pulidos se hacen respetándola (orden, grupos, iconos, textos, diálogos apilados).

**Plantilla de entrada activa (sección 4):** `ID · estado · Qué · Archivos · Cómo probar · Siguiente paso`.

---

## 4. ESTADO VIVO

### ✅ YA EXISTE · NO PROPONER (comprobado en el código y en `HISTORIAL`, 28 nov; ampliar cada vez que algo se haga)
- **PULIDO-VIDEO-1 ✅ (30 nov; Ariel: «ya funciona»):** reproductor de video: «Editar este video…» y su submenú con iconos `ic_tl_*`; títulos de Temporizador, Capítulos, Subtítulos con IA, Pista de audio, Volumen extra y Marcadores sin emoji. Dejados a propósito: chips de la barra (🔄 📺 😴) y mensajes en pantalla (HUD). No proponer de nuevo (R13).
- **PULIDO-CANALES-2 ✅ (30 nov; Ariel: «ya funciona»):** filas de los menús de pulsación larga de un canal (con y sin ★ Favs) con iconos vectoriales `ic_ch_*` (top, up, down, share, pin, edit, alarm, swap, shield) más `ic_vp_folder` e `ic_visibility`; `noteLabel` y `alarmLabel` sin glifo. No proponer de nuevo (R13).
- **PULIDO-CANALES-4 ✅ (1 dic; Ariel: «ya funciona»):** diálogos «Mover… a…» (un favorito o varios elegidos) con icono de carpeta por grupo, «Grupo nuevo…» y «Quitar de…». **Canales queda pulido** (PULIDO-CANALES-1 a 4). Dejado a propósito: chips de la cabecera y de grupo, ánimos y avisos (toasts). No proponer de nuevo (R13).
- **PULIDO-CANALES-3 ✅ (1 dic; Ariel: «ya funciona»):** menú de un grupo de favoritos (mantener pulsado su chip) con iconos `ic_ch_left`, `ic_ch_right`, `ic_ch_upload`, lápiz, pin y papelera. No proponer de nuevo (R13).
- **PULIDO-CANALES-1 ✅ (30 nov; Ariel: «ya funciona»; `M3uActivity.kt`):** títulos de diálogo de Canales sin emoji (Guía, Desde otro dispositivo, Enviar, Xtream, grupo, Otras fuentes, Respaldos, Exportar, Importar). Dejados a propósito: chips de la cabecera, ánimos, chips de grupo, toasts y botones de diálogo. **PULIDO-CANALES-2 🧪 entregado (abajo).** No proponer de nuevo lo ya hecho (R13).
- **PULIDO-AJUSTES-1 ✅ (30 nov; Ariel: «ya funciona»):** buscador de Ajustes con lupa vectorial; filas «Guía de programación (EPG)» y Tema automático sin emoji; los avisos (toasts), los títulos ✅/⚠️ y los símbolos dentro de textos de ayuda se dejan a propósito. No proponer de nuevo (R13).
- **PULIDO-MAS-1 ✅ (30 nov; Ariel: «ya funciona»):** hoja «Más» sin doble icono en «Volumen extra», «Modo incógnito», «No vistos», «Guía de inicio» y «Carpetas…». Dejados a propósito: pantallas de bienvenida y avisos (toasts). No proponer de nuevo (R13).
- **PULIDO-TALLER 1 a 7 ✅ y TALLER-IMG-1/2/3 ✅ (30 nov; Ariel: «ya funciona todo», lote `v3.59` instalado):** Taller pulido: sin recuadros apilados en Convertir (1), «Nuevo proyecto» en 4 grupos con iconos vectoriales (2), «Imágenes editadas» con miniatura, nombre corto e icono propio (3, IMG-1/2/3: abrir, compartir, cambiar nombre, borrar), «Convertir» sin textos cortados (4), filas con icono y subtítulo que cabe (5), menús de proyecto e imagen con iconos (6), «Cortar», «Usar con otra herramienta» y nombres de herramienta sin emoji (7). Líneas en `HISTORIAL`. **Regla que sigue (R14):** transparencia de paneles = estilo de Ariel, no se toca. No proponer de nuevo (R13). **Pendiente solo si Ariel lo pide:** el emoji de los filtros viejos del Taller ya no existe (los chips son texto); las notas de lección y las tablas de arriba siguen vigentes.
- **TEMAS-10 ✅ (30 nov):** Ajustes › Respaldo › «Respaldo de mis fondos» (zip aparte con Mi imagen y Mis fondos; al importar se añade, sin duplicar). No proponer de nuevo.
- **VED-1 ✅ (30 nov):** Taller › Nuevo proyecto › «🎬 Editor de video» (recortar, girar, voltear, velocidad 0.5×–2×; sale «(editado).mp4»). No proponer de nuevo.
- **CONV-3 ✅ (30 nov):** Convertidor › al elegir MP3 o WAV aparecen «Mono» y «Volumen parejo». No proponer de nuevo.
- **Editor de imágenes IMG-1 ✅ (30 nov):** Taller › Nuevo proyecto › «🖼 Editor de imágenes» (recortar, girar, color, texto). No proponer de nuevo.
- **Convertidor y retoques ✅ (30 nov):** Taller › Convertidor a MP3 (128 a 320 kbps), M4A, WAV y MP4 (tamaño y calidad), en cola con cancelar (CONV-1, CONV-2); encabezados de grupo en Ajustes › Interfaz (AJUSTES-GRUPOS-1); «Teléfono»/«TV» junto al icono de salida (SALIDA-ETIQUETA-1); artista · álbum en el panel expandido (PLAYER-ARTISTA-1); estado de Más a 12 sp (MAS-12SP). No proponer de nuevo.
- **Lote de la 3.53–3.54 ✅ (30 nov):** editor de temas en 4 pestañas con secciones plegables (EDITOR-1), «Mis fondos» en el editor (FONDOS-2), tamaño de texto e iconos dentro del tema (EDITOR-2), esquinas Suave/Muy redondeada/Recta/Mixta (EDITOR-3), temas en el respaldo y hex exacto en temas propios (TEMAS-9), sin pie de redes en listas (PIE-2), cabecera sin número (VERSION-2), aviso al unir audios no .m4a (UNIR-2), iconos propios en Interfaz y «Quitar lista» (ICONOS-2), botones del video más grandes (BOTONES-2), mini reproductor oculto si está vacío (MINIBARRA-2), barra y pestañas sobre panel (CABECERA-2). No proponer de nuevo.
- **Lote `v3.52` ✅ (29 nov):** «Mis fondos» (FONDOS-1: galería de hasta 30 imágenes propias, un toque la pone, cambio al azar cada día; no se meten imágenes en el repo), TEMA-VISTA-2 (vista previa a pantalla completa, mini fija de 88 dp) y README-2. No proponer de nuevo.
- **Lote `v3.50` ✅ (29 nov):** índice A–Z (INDICE-AZ-1), videos en cuadrícula (VIDEO-GRID-1), deslizar filas (DESLIZAR-1), barras animadas del reproductor (BARRAS-1), vista previa grande y mini fija del editor de temas (VISTA-GRANDE-1), pantalla de Tema automático por hora (TEMA-HORA-2) y aviso final de Dividir/Cortar (NOTIF-FIN-1). No proponer de nuevo.
- **Fundido (crossfade) entre pistas (comprobado el 29 nov, tarde, leyendo `PlayerCore.kt`):** YA EXISTE dentro de GAPLESS-1 (27 nov): Ajustes › Reproducción › «Fundido entre canciones» (Apagado · 2 s · 4 s · 6 s, clave `xfade`; `PlayerCore.xfadeSec`, `startXfade`, `cancelXfade`, `NextTrack.tick`) y también en modo sin pantalla (`hlCrossfade`); con fundido activo tiene prioridad sobre «Sin pausa». `crossfade1` ⛔ sin parche: no proponerlo (R13).
- **Más ideas comprobadas el 29 nov:** volver al canal anterior, marcar visto a mano, cola reordenable con ↑ ↓ (`showQueue()`), siguiente automático de episodios, temporizador al fin de la pista, apagar la pantalla con audio en segundo plano. Dictado por voz en Canales (VOZ-1 ✅) y, desde el 29 nov, también en el buscador de Pistas/Videos (VOZ-BIBLIOTECA-1 ✅).
- **Las 5 ideas del cierre del 26 nov, comprobadas el 28 nov (noche):** REANUDAR-TV ya existe en `MainActivity.kt` (`pendingResume` + `TvController.seek`, toast «⏩ Retomando en …», `carryPos` al pasar del teléfono al TV, `Store.saveResume`/`resumeAt`); IMPORTAR-GRUPO-1, DESHACER-UNIR-1 y ACCESO-4 ✅ (líneas en `HISTORIAL`, TAG-3.22/3.24); 🧹 «Sin ver hace tiempo» solo en enero. Esa lista del 26 nov está SUPERADA: no volver a proponerla. Sin ideas nuevas en cola: pedir a Ariel capturas o ideas (R13).
- **Menús largos y reproductor expandido (comprobado el 28 nov, noche, leyendo `MainActivity.kt`, `VideoPlayerActivity.kt` y `player_bar.xml`):** MENUS-2 ✅ (hoja Más en 2 columnas con grupos e iconos, MAS-1/UI-1; ⋯ del video con submenú «✂️ Editar este video…») y PLAYER-ART-1/PLAYER-TIPS-1 ✅ (carátula centrada, nombre de cada botón con pulsación larga). Las notas ⬜ viejas «menús largos (Más ~20, ⋯ del video 11)» y «reproductor expandido: carátula 16:9 y 7 iconos sin etiqueta» están SUPERADAS: no proponerlas (R13). Sin captura que lo muestre, no se toca «el aleatorio tapa una fila» del panel (`btnShuffle` ya va en la misma fila que ⏮ ▶ ⏹ ⏭ 🔁). **TEMAS-8l (comprobado el 28 nov, noche, en `MainActivity.kt`):** las filas de grupo («＋» de Taller y Nuevo proyecto) YA se pintan con `accentColor()` = `Themes.accentNow` (hex exacto); el subtítulo de grupo es gris a propósito. Lo único que sigue con el color de la paleta más parecido son los botones e interruptores de los diálogos del sistema (~190 `AlertDialog.Builder`, sin gancho global, sin compilador): ⛔ sin parche, la diferencia es mínima; solo si Ariel lo pide con una captura donde se note.
- **Ver más tarde:** VER-DESPUES-1 (⋮ de un video; lista «🕓 Ver más tarde»; se quita al terminar o pasar del 90 %).
- **Primer arranque guiado:** BIENVENIDA-1 (3 pantallas, solo en instalación nueva; Más › «👋 Guía de inicio»).
- **Colecciones propias de canales:** FAV-GRUPOS-1 (grupos de favoritos con chips, «📁 Mover a grupo…»), con MULTI-FAV-1, GRUPOS-ORDEN-1, ACCESO-2/4 (acceso directo de un grupo), EXPORTA-GRUPO-1 e IMPORTAR-GRUPO-1.
- **Búsqueda:** BUSCA-1 (🔍 principal › «Buscar en Canales ›»), BUSCA-TODO-1 (todas mis listas), BUSCA-OTRA-1, BUSQ-RECIENTES-1, VOZ-1 (🎤), EPG-BUSCAR-1, BUSCAR-X-1, BUSCA-UNIR-1. Resultado unificado (aquí + otra biblioteca + canales): BUSCA-UNIF-1 ✅. Buscador del diálogo «Álbum» con «Sueltas»: ALBUM-3 ✅.
- **Cortar y editar:** CORTAR-1a/1b/2/3 (`CutAudio.kt`, `VideoCut.kt`), DIVIDIR-1/2, UNIR-1, REDUCIR-1, QUITAR-AUDIO-1, TONO-1, TALLER-1 y sus ideas (renombrar, compartir varios, nombre al unir, limpiar antiguos 🧪).
- **Canales (cabecera):** ya aligerada por CANALES-1/2 y VISTA-3 (acciones y ánimos dentro de la lista, se van al bajar). Sin captura nueva, no tocar.
- **Pasar entre teléfono y TV:** REANUDAR-TV (de la lista al TV retoma el punto), «📺 TV» del reproductor de video (desde el punto actual), TRAER-1 (TV → teléfono), TV-2 (buscar TVs), ESTADO-TV-1 (color del botón de salida), LLEVAR-TV-1 🧪 (música teléfono → TV).
- **Aspecto:** INTERFAZ-1/2 ✅ (color y tamaño de iconos de menús; barra inferior iconos/texto), TEMAS-8a a 8h ✅ (selector de acento con hex y barras, desenfoque del fondo, compartir/importar temas, tema automático por hora, aviso de contraste, acento al azar cada día, Mis colores), TEMAS-8a-2, TEMAS-8j y 8k ✅ (hex exacto y dibujos XML con hex exacto + «Restablecer apariencia» en Ajustes › Interfaz; no proponer de nuevo), FONDO-PANEL-1 ✅ (paneles translúcidos sobre la imagen de fondo + «Transparencia de paneles»), TEMAS-1 a 7, FONDO-IMG-1, FONDO-ARTE-1 y TEMAS-4 ✅, COMPACTO-1 (filas compactas), AJUSTES-FILAS-1 (iconos en Ajustes), SOFA-1, TEXTO-TAM-1, LOTE VISUAL 3 🧪 (carátula y nombres de botones del reproductor expandido).
- **Volumen:** VOLUMEN-1 ✅ (+3/+6/+9 dB) y VOLUMEN-2 ✅ (nivel «Parejo»: mide cada pista y la iguala; mismo toque de Más › «🔊 Volumen extra»). **Vocabulario:** «Lista M3U» y «Listas de reproducción» anotadas en `VOCABULARIO.md` (VOCAB-5 ✅).
- **Video: pasar solo al siguiente al terminar:** ya existe (`VideoPlayerActivity`, `setOnCompletionListener`: al acabar, `playAt(index + 1)`; con canales en vivo no, a propósito, ZAP-2; respeta «al terminar este video» del temporizador). Comprobado en el código el 28 nov.
- **Accesibilidad (TalkBack):** casi cubierta: 31 `contentDescription` en los layouts para 29 imágenes/botones de icono (comprobado el 28 nov). No proponer.
- **Errores al `/log`:** DIAG-2 ✅ (`DebugLog.err`; 47 `catch` que importan anotan «ERR dónde: Clase · mensaje»; los de limpieza siguen vacíos a propósito). **Editar título/artista/álbum de una pista:** EDITAR-TAG-1 ✅ (⋮ › «Editar título, artista y álbum…», dentro de CASTV, clave `tag|`). No proponer de nuevo.
- **Chips y buscador translúcidos con fondo:** FONDO-PANEL-2 ✅ (`castvChipBg`). **Copia de Google sin la clave Xtream:** RESPALDO-NUBE-1 ✅ (`castv_xt.xml` excluido). No proponer de nuevo.
- **Build:** OPT-BUILD-1 ✅ (R8 y `shrinkResources` ya activos en Release; no volver a proponerlo).
- **Sin tocar a propósito:** SERVIDOR-CLAVE-1 ⛔ (ver «Descartado»).
- **Descartado o en pausa:** GIRAR-1, CAPTURA-1, COLOR-ART-1, AMOLED-1 (⛔); COMPAT-TV-1 (⏳).

### ▶ RETOMAR AQUÍ (1 dic 2026)
- **UNIR-4 ✅ (1 dic; Ariel: «ya funciona»):** unir audios de cualquier formato: si todos son .m4a iguales, sin recodificar; si no, se recodifican a AAC como «(unido).m4a» (`VideoJoinRe`, `video = false`); ya no hay límite «solo .m4a» (UNIR-2 queda superado). No proponer de nuevo (R13).
- **UNIR-3 ✅ (1 dic; Ariel: «ya funciona todo»):** unir videos que no son iguales (otro giro, códec, tamaño o audio): primero la unión rápida sin pérdida; si no cuadran, `VideoJoinRe` los une recodificando (H.264 + AAC, tamaño del primero, lado largo máx. 1920, bandas negras) como «(unido).mp4». No proponer de nuevo (R13). Pendiente solo si Ariel lo pide: elegir vertical u horizontal antes de unir; unir también fotos.
- **TALLER-PRO · ▶ en curso (CONV-1 y CONV-2 ✅ en `HISTORIAL`; IMG-1 y CONV-3 ✅ (30 nov); VED-1 ✅) (30 nov; Ariel: «quiero poder convertir cualquier video en mp3 etc, un convertidor super potente y más adelante un editor de imagen y de videos potentes, y que todo se use en el Taller»; subió `Mp3Converter`, `AudioExtractor`, `VideoJoin`, `CutAudio`, `LameEncoder`, `Workshop`, `VideoMute`, `VideoReduce`).** **Revisado en el código (R13):** `Mp3Converter.convert` YA convierte a MP3 el audio de cualquier video o audio que el teléfono pueda decodificar (decodifica con MediaCodec y codifica con LAME; 192 kbps estéreo, 128 mono; admite tramo, destino y cancelar); `VideoReduce` ya usa Media3 Transformer (H.264 + AAC); NO existe ningún codificador AAC/.m4a ni salida WAV propia. **Plan CONV-1 (un archivo nuevo `AudioConvert.kt`, sin tocar `Mp3Converter.convert`, R1):** pantalla «🔄 Convertidor» en el Taller: elegir uno o varios audios/videos y el formato de salida: **MP3** (128 / 192 / 256 / 320 kbps, reutiliza LAME), **M4A/AAC** (Media3 Transformer con el video quitado, mismo patrón de `VideoReduce`: archivo temporal y copia a Descargas), **WAV** (PCM sin pérdida, nuevo bucle de decodificación); cola con avance «2 de 5», cancelar, aviso al terminar (`LinkJobNotifier`), nombres `… (convertido)` para que el Taller los reconozca; esto además resuelve «Unir audios: convertir a .m4a». **CONV-2:** video → MP4 (calidad y tamaño a elegir, solo video, velocidad) sobre `VideoReduce`. **CONV-3:** audio → audio con mono/estéreo y volumen parejo. **Después:** IMG-1 (editor de imágenes) y VED-1 (editor de video con Media3). **Sin ffmpeg por defecto** (decisión de Ariel del 24 nov, sigue vigente salvo que la reabra): salidas posibles MP3, M4A/AAC, WAV y MP4 (H.264/HEVC); no MKV, AVI ni FLAC. **CONV-3 ✅:** Mono y Volumen parejo solo en MP3 y WAV (M4A y MP4 no; la velocidad queda fuera: Media3 sin compilador). **Orden decidido por Ariel (30 nov, «lo pondremos todos»): primero IMG-1 y después CONV-3 (R2b, sin pedir otro «Dale»).** **IMG-1 ✅ y CONV-3 ✅ (Ariel, 30 nov: «todo funciona»; líneas en `HISTORIAL`).** Nota: las imágenes editadas se listan en el Taller desde TALLER-IMG-1 ✅. **VED-1 🧪 entregado (30 nov, parche `VED-1.patch`: `VideoEdit.kt` nuevo, `Workshop.kt`, `MainActivity.kt`). El build de `main` FALLÓ (log de Ariel, 30 nov, paso TESTS-1): `VideoEdit.kt:376 Unresolved reference: create`, porque en Media3 1.3.1 `SpeedChangeEffect` no tiene `create()`; se construye con `SpeedChangeEffect(speed)`. Arreglo entregado: parche `VED-1b.patch` (una línea, `git apply --check` OK sobre el `VideoEdit.kt` del parche); era el único error del compilador. **Build de `main` en VERDE tras `VED-1b` (Ariel, 30 nov).** Sigue 🧪 hasta que Ariel lo pruebe en el teléfono y diga «ya funciona» (R3). Siguiente: etiqueta `v3.59` (R12) para instalar el APK y probar todo junto.** Recodifica con Media3 Transformer (H.264 + AAC, bitrate ≈ 90 % del original entre 1 y 12 Mbps): `ClippingConfiguration` para el tramo, `ScaleAndRotateTransformation` (volteo y giro en dos efectos, el giro se pasa en sentido contrario al reloj), `SpeedChangeEffect` + `SonicAudioProcessor` para la velocidad (tono conservado). **Riesgo (R4, sin compilador):** `SpeedChangeEffect`/`SonicAudioProcessor` dependen de la versión de Media3: si el build falla, pedir el mensaje de GitHub Actions; lo primero que se quita es la velocidad. **Cómo probar:** Taller › Nuevo proyecto › Editor de video › elegir un video › mover Inicio/Fin, ↻ Girar, ↔/↕ Voltear, velocidad → Guardar; revisar el «(editado)» en Descargas (duración, giro y sonido) y que aparezca en el Taller como «🎬 Editado». Probar también cancelar a mitad. **Siguiente:** con el «ya funciona» de Ariel, pasar VED-1 a `HISTORIAL` y proponer la etiqueta (R12); si falla, corregir.
- **ESTADO (30 nov; Ariel: «ya probé todo y funciona»).** ✅ y movidos a `HISTORIAL`: PIE-2, VERSION-2, UNIR-2, ICONOS-2, BOTONES-2, MINIBARRA-2, CABECERA-2, README-3, EDITOR-1/2/3, FONDOS-2 y TEMAS-9 (lote de la `v3.53` a la `v3.54`). **Etiquetas (R12):** la mayor confirmada es `v3.59` (Ariel, 30 nov: instalada y probada, lleva VED-1, TEMAS-10, imágenes del Taller y los 7 pulidos); `v3.61` ya publicada el 1 dic (Ariel; la mayor vista con `git ls-remote`); la siguiente sería `v3.62`. Comprobar siempre con `git ls-remote` antes de proponer. Comprobar siempre con `git ls-remote` antes de proponer una etiqueta: nunca dar por buena la anotada. **IMG-1 y CONV-3 ✅ (30 nov).** VED-1 ✅ (30 nov). TALLER-PRO cerrado: CONV-1/2/3, IMG-1 y VED-1.
- **PARA MÁS TARDE (anotado el 30 nov; ampliado el 1 dic). Nada de esto se hace sin el «Dale» de Ariel (salvo «quiero todo», R2b); antes de proponer, R13.**
  - **2. Grabar una pasada con el teléfono girado (horizontal y, si hay, tableta)** para evaluar la orientación: en el video de 10 partes todo estaba en vertical, no se evaluó.
  - **3. Ideas del análisis del video (30 nov, «pasa todo de golpe»):** (a) encabezados de grupo en Ajustes › Interfaz ✅ (AJUSTES-GRUPOS-1); (b) artista · álbum en el panel expandido ✅ (PLAYER-ARTISTA-1); el fondo desenfocado de la carátula NO se hizo (hay carátulas con bandas negras propias, no tocar sin probar con varias); (c) Canales en una sola fila: no se hace (la cabecera de acciones ya va dentro de la lista, CANALES-1/2); (d) Unir audios: convertir a .m4a ✅ resuelto con el Convertidor (CONV-1: Taller › Convertidor › M4A; el aviso de UNIR-2 ya dice «conviértelo antes»); (e) nombre corto junto al icono teléfono/TV ✅ (SALIDA-ETIQUETA-1); (f) texto de estado de Más a 12 sp ✅ (MAS-12SP).
  - **4. Para el demo (creador de Facebook y de VLC):** revisar de principio a fin sin pie de redes ni número en la cabecera, mostrar Taller, subtítulos con IA, pasar al TV y temas; VLC es GPL: solo inspiración, nada de nombre, iconos ni código (R7). Steve Jobs falleció en 2011: el análisis vale para cualquier diseñador.
  - **5. Siguen igual:** COMPAT-TV-1 ⏳ (TV del amigo), idioma «Automático» de subtítulos pausado/cerrado.
  - **6. Pulido que solo se hace con captura o con el «Dale» de Ariel (1 dic; lo que se dejó a propósito, R14 y R13):** chips de la cabecera de Canales (📡 ☆ 🗑 🔎 📅 👁 ⚠), ánimos (😴 🎭 🧠…) y chips de grupo («📁 nombre»); botones de diálogo con emoji («🔑 Xtream», «📲 Desde otro dispositivo (QR)», «📤 Enviar esta lista…»); las 3 pantallas de bienvenida; los chips de la barra del reproductor de video (🔄 📺 😴) y sus mensajes en pantalla (HUD: ▶ 1x, ☀, 🔊…); los avisos (toasts) con emoji. Cambiarlos exige ver una captura de cada uno.
  - **7. Etiqueta (R12):** `v3.61` ya está publicada; PULIDO-CANALES-4 está en `main` (commit `3e1b2ca`): comprobar con `git tag --contains 3e1b2ca` si `v3.61` lo incluye; si no, la próxima etiqueta es `v3.62` cuando haya lote nuevo o al cerrar el objetivo.
  - **8. Ya pulido, no repetir (R13):** Taller (1 a 7 e imágenes), Ajustes (PULIDO-AJUSTES-1), hoja «Más» (PULIDO-MAS-1), reproductor de video (PULIDO-VIDEO-1) y Canales (PULIDO-CANALES-1 a 4). No quedan ideas de pulido en cola: lo siguiente sale de capturas, videos o ideas nuevas de Ariel.
  - **Errores míos de este análisis, no repetir:** el botón de girar del video ya existe (GIRO-1); el menú Más no tenía textos cortados; Canales no ocupa casi toda la pantalla (la cabecera de acciones se va al bajar); para legibilidad sobre imagen ya existen Oscurecer, Desenfoque y Transparencia de paneles.
- **Archivo (29 nov):** los bullets de ESTADO/CIERRE/LOTE del 24 al 28 nov (ya ✅ y en `HISTORIAL`) se movieron a `CHANGELOG_ARCHIVO.md`; solo se consulta si hace falta un detalle viejo. No se pasa al retomar.

### Cola de pendientes (uno a la vez, en este orden; ideas tomadas de `reproductor-IPTV` (MIT) y `kino-light` (Apache): solo ideas, código propio en Kotlin, sin nombre ni logo de Kino)
Lote v3.22 completo, ✅ y etiquetado (`v3.22` instalada). Lote v3.24 completo y ✅ (`v3.24` instalada). Lote v3.25 completo y ✅ (etiqueta `v3.25` propuesta, sin subir). Widget de favoritos y canal a una hora: ver LOTE v3.26 (🧪). COMPAT-TV-1 ⏳ espera la visita a la TV del amigo (no sugerirlo hasta que él lo diga).

### Notas de revisión (24 nov; salen de los videos, las capturas y el código; Ariel pidió hacerlo todo esa misma noche)
- **ALMAC-1 · ✅ verificado en código, sin parche** · `toggleTrash()` guarda la opción, muestra el aviso y vuelve a pintar la fila (`render()`); el desajuste del video se explica por dos toques seguidos (los avisos se ponen en cola). No es un fallo.

**Verificado en los videos (24 nov, v3.9):** sin cierres ni errores; Actualizaciones («Estás al día», 3.9 = GitHub v3.9), Respaldo y QR, Acerca de, Más, Ordenar, Artista/Álbum, Temporizador, Velocidad, Incógnito, reproductor de música y de video, canal en vivo con «● EN VIVO», Herramientas, revisión de 2235 canales y chips de ánimo. «Duplicados: ninguno» en esos videos es anterior a DUP-1 ✅.
**Lección (27 y 29 nov, repetida en EDITOR-2):** antes de entregar un parche, buscar en las líneas `+` cualquier `//` seguido de `)`, `{` o `}` en la misma línea (`grep -n "//.*[){}]"`): lo que quede después del `//` se comenta. En una línea de declaración, la `{` va ANTES del comentario `// [ID]`, nunca después (si no, queda comentada y el build falla). Antes de entregar un parche, revisar que ninguna llave quede dentro de un comentario. **Lecciones (24 nov):** (a) Si `cp` dice «No such file or directory» al subir el changelog, las tarjetas del chat aún no se descargaron a Descargas: comprobar con `ls -l ~/storage/downloads/*_v<N>.md` antes de repetir la línea. (b) La IP del teléfono cambia: usar la de Ajustes › Emisión al TV, nunca una fija. (c) Ariel puede pasar videos largos cortados en partes (`parte_000.mp4`…): se miran por fotogramas; si falta una parte, pedirla.
**Lección (30 nov, TEMAS-10):** en Kotlin los comentarios `/* */` se anidan: nunca escribir `/*` dentro de un comentario ni de un KDoc (por ejemplo `gal/*.jpg`); escribirlo con palabras. Antes de entregar, buscar en las líneas `+` el texto `/*` fuera del inicio de un KDoc y comprobar que las aperturas y los cierres de comentario coinciden.
**Lección (30 nov, VED-1):** sin compilador, las APIs de Media3 (1.3.1) no se dan por sabidas: `SpeedChangeEffect` es una clase con constructor, no tiene `create()`. Antes de entregar, buscar en el código ya existente (`VideoReduce`) cómo se usa cada clase de Media3 y copiar ese patrón. Si el build falla, Ariel pasa el log (`logs_*.zip`) y se busca `e: file:` en el paso TESTS-1.
**Lección (30 nov, PULIDO-CANALES-2):** `object CastvIcons` no vive en `CastvIcons.kt` (ese archivo no existe): para ver una clase cuyo archivo no se conoce, `grep -rl "object NOMBRE" app/src/main`. Los iconos de menú son dibujos `<vector>` 24 dp con `fillColor` `#FFFFFFFF`; `CastvIcons.item` los tiñe. Nuevos dibujos: prefijo `ic_ch_` (Canales); se comprueba su forma dibujándolos antes de entregar.
**Lección (29 nov, TEMAS-9):** cada archivo de preferencias nuevo se añade a `Backup.FILES` en la MISMA entrega que lo crea (se olvidó con `castv_themes` en TEMAS-6 y los temas no viajaban en los respaldos). Y al ampliar una clase de datos (como `MyTheme`), buscar TODAS las llamadas al constructor (`grep -n "MyTheme("`): una quedó con el constructor viejo y perdía datos al renombrar.
### Pendientes sueltos
- ✅ QR-1, EPG-1 y XTREAM-1 hechos (ver `HISTORIAL`). ✅ QR-2a y QR-2b hechos (ver `HISTORIAL`).
- ✅ EPG-1b hecho (24 nov; problema original: con Free-TV la cabecera trae más de 100 guías y la app lee solo las 3 primeras; idea: elegir las guías por el país de los `tvg-id` (`.it`, `.es`…), tope ~6 descargas).
- ⛔ Catch-up descartado (24 nov): Ariel no tiene cuenta Xtream y en listas M3U no existe archivo; si algún día usa Xtream, él avisa. Ya hechas: QR-1, FUENTES-1, ATOMIC-1, TESTS-1. Descartado: despliegue escalonado, espejos de descarga, telemetría, interfaz Compose/Android TV, paquetes webOS/Tizen/Roku.
- ⏳ COMPAT-TV-1: arreglo para la TV del amigo, solo cuando Ariel pruebe allá y pase el `/log` (el diagnóstico ya está ✅; el `/log` ya oculta claves con LOG-1 ✅).
- ✅ Modelo y versión de la TV: hecho (TV-INFO-1, ver `HISTORIAL`).
- ✅ WIDGET-1 hecho (24 nov, ver `HISTORIAL`).
- ✅ (hecho como SERVICIO-1) la reproducción de música del teléfono sobrevive a cerrar la app.
- ⛔ Android Auto / Android TV: descartado por el momento (Ariel, 24 nov); si algún día lo quiere, él avisa.
- ⛔ Pistas de audio/subtítulos embebidos con libvlc/ffmpeg: descartado (Ariel, 24 nov: no quiere meter libvlc ni ffmpeg).
- Verificado 23 nov: temporizador de apagado y velocidad ya existen en música (`MainActivity.kt`); el temporizador también en video (GESTO-2). Velocidad en video, verificado 23 nov: solo existe al mantener pulsado (1.5×/2×/3×), no hay selector (ver SPEED-1).

### Descartado (⛔)
SERVIDOR-CLAVE-1 (28 nov, decisión de Ariel: «Deja ese hueco, no quiero dañar nada y todo funciona bien»): el servidor del teléfono (`MediaServer.kt`) responde sin clave a cualquier equipo de la misma Wi-Fi (`/video/<id>`, `/audio/<id>`, `/relay/<enlace>` y `/log`). **No proponer ni tocar** salvo que Ariel lo pida. Plan que se había ofrecido, por si algún día lo quiere: (1) `/log` solo desde el propio teléfono; (2) clave al azar en las rutas del TV (`TvSend.kt` y donde se arman las URL).
Widget con la app cerrada (mover la reproducción a un servicio) y libvlc/ffmpeg/pistas embebidas (24 nov, decisión de Ariel): no proponer. WIDGET-1 se queda como está (✅).
Android Auto / Android TV (24 nov, decisión de Ariel: «por el momento»): no evaluar ni proponer; si lo quiere, él avisa.
Subtítulos con IA (Whisper), idioma «Automático» y mejoras: **CERRADO por Ariel (23 nov)**; no tocar ni proponer. Si algún día quiere mejorarlo, él avisa (al retomar, pedir antes `jni_whisper.cpp` y `WhisperLib.kt`).
`Platzi-Download` y `Youtube_Downloader` (23 nov): no aportan a castv y descargan contenido de terceros; no se toman ideas de ellos.
Catch-up (24 nov, sin cuenta Xtream), Chromecast/AirPlay, DRM, subtítulos con IA en segundo plano con servicio, guardar el modelo de Whisper en Download, control por 36669 con certificado ajeno, flechas/OK/teclas por DLNA (la TV no expone ese servicio), `SetMute` como silencio (la TV lo ignora).
LOG-1 ya no está descartado: se hizo y quedó ✅ el 23 nov (ver `HISTORIAL`).

---

## 5. REFERENCIA RÁPIDA DEL CÓDIGO (hasta que exista MAPA.md)

Archivos conocidos en `app/src/main/java/com/castv/app/`: `MainActivity.kt` (pantalla principal, mini reproductor, Más, ecualizador, `playLink`), `VideoPlayerActivity.kt` (reproductor de video, gestos, PiP, subtítulos, foco de audio), `M3uActivity.kt` + `M3uParser.kt` + `Catalog.kt` + `Regions.kt` + `Logos.kt` (canales), `MediaServer.kt` (servidor, `/relay`, `/live`, buffer), `TvController.kt` (DLNA), `TvSend.kt`, `Store.kt` (datos), `Backup.kt` (+ parciales para compartir), `AutoBackup.kt` (copia diaria), `ShareProvider.kt` (archivos para compartir), `SettingsActivity.kt`, `AboutActivity.kt`, `ParentalPin.kt`, `PortDialog.kt`, `CastvService.kt`, `CastvUtils.kt`, `Zap.kt` (ZAP-1/ZAP-2: lista de canales para ⏮ ⏭, en TV y en teléfono), `AltSource.kt` (AUTO-FUENTE-1: otras fuentes de un canal), `WeeklyCheck.kt` (REVISION-SEMANAL-1), `DebugLog.kt`, `Thumbs.kt`, `AudioExtractor.kt`, `LameEncoder.kt` + `Mp3Converter.kt` (VIDEO-MP3-1) + `LinkDownload.kt` (VIDEO-MP3-1b), `PlayerCore.kt` (dueño del MediaPlayer; SERVICIO-1; GAPLESS-1: `NextTrack`/`Xfade`), `CastvFavsWidget.kt` (FAV-WIDGET-1), `ChannelAlarm.kt` (CANAL-HORA-1), `Workshop.kt` (TALLER-1: reconoce por nombre lo generado y guarda los «quitados» en `castv_work`), `SavedFile.kt` (MP3-ABRIR-1; CARPETA-1: `inDownloads`, `openFolder`), `CutAudio.kt` (CORTAR-1a/2, TONO-1), `VideoCut.kt` (CORTAR-1b), `VideoSplit.kt` (DIVIDIR-1/2: plan por peso o por duración + partes .mp4; CARPETA-1b: botón 📂 Ubicación), `VideoJoin.kt` (UNIR-1; UNIR-3/4: `needsRecode`), `VideoJoinRe.kt` (UNIR-3: une recodificando con Media3), `VideoReduce.kt` (REDUCIR-1: Media3 Transformer), `VideoMute.kt` (QUITAR-AUDIO-1), `VideoEdit.kt` (VED-1: recortar, girar/voltear y velocidad con Media3), `WhisperModel.kt`, `WhisperLib.kt`, `SubtitleGen.kt`; C++ en `app/src/main/cpp/` (whisper.cpp v1.9.3; `jni_lame.cpp` + `lame/` = LAME 3.100 para VIDEO-MP3-1).
Preferencias: `castv`, `castv_lib`, `castv_subs`, `castv_stats`, `castv_work` (TALLER-1), `castv_themes` («Mis temas»; desde TEMAS-9 va en el respaldo).
