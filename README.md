# CASTV

Reproductor para Android que **envía tus videos, tu música y tus canales en vivo al TV por la red Wi-Fi** (DLNA/UPnP). Elige algo en el teléfono y suena o se ve en la tele, con controles en el teléfono, en la notificación, en la pantalla de bloqueo y en un widget de inicio. También reproduce todo en el propio teléfono.

Creado por **Ariel De Jesus Bueno**.

> Estado: la última versión publicada está en [Releases](https://github.com/arieleljefe/castv-app/releases) (la app también la muestra en Ajustes › Acerca de). Lo marcado **«en prueba»** en esta página ya está en el código, pero aún no se confirmó en el teléfono. Probada con un Samsung Galaxy S21 Ultra, un TV JVC (Vidaa) y equipos DLNA de Windows (Reproductor de Windows Media). Si tu TV usa otro sistema, puede que algún detalle cambie (ver [Problemas frecuentes](#problemas-frecuentes)).

---

## Qué hace

### Música y video
- Escanea los **videos** y la **música** del teléfono; vistas por **carpetas**, **artista** y **álbum**, con orden configurable y buscador.
- **Salida a elegir: TV o teléfono**. Si cambias de salida a mitad de algo, la app pregunta si quieres seguir desde el mismo segundo.
- En el TV: **pausa, avance, retroceso (±10 s), barra de progreso y volumen** (también con los botones de volumen del teléfono).
- **Continuar** donde te quedaste, **Ver más tarde**, favoritos, **cola de reproducción**, **listas propias**, aleatorio y repetir.
- Reproductor de video propio en el teléfono: pantalla completa, **gestos** (deslizar para adelantar, doble toque, zoom), **subtítulos** `.srt` / `.vtt` con estilo y retraso (y los puede generar con IA, en el propio teléfono), **velocidad** de 0.5× a 2×, repetir tramo A-B, **capítulos** de MKV/MP4, volumen extra y bloqueo de pantalla.
- **Temporizador de apagado** con fundido de volumen, **ecualizador**, **volumen extra** y volumen parejo entre pistas.
- Letras `.lrc` sincronizadas, carátula grande y pantalla completa «Reproduciendo» con los colores de la carátula.
- **Editar título, artista y álbum** de una pista, **eliminar** música y videos desde la app (en Android 11 o superior, a la papelera de Android o para siempre) y detectar **duplicados**.
- Controles en la **notificación**, en la **pantalla de bloqueo**, en un **widget** de inicio y en **cuatro atajos** al mantener pulsado el icono de la app: *Continuar video*, *Música*, *Canales en vivo* (con PIN, si lo tienes puesto) y *Cámaras* (este último, en prueba).

### Elegir el TV
- Al enviar algo la app pregunta **«¿A qué TV?»**: muestra las TVs guardadas, cuál contesta y cuál usaste la última vez, y permite **buscar una nueva** o olvidar una (manteniéndola pulsada). Se puede apagar en Ajustes › Emisión al TV.
- No pregunta al cambiar con ⏮ ⏭ ni al pasar sola a la siguiente, y la reconexión automática **no salta a otra TV**.
- Recuerda las TVs que ha visto, también las que no responden a la búsqueda normal de la red.
- Controla **una TV a la vez**.

### TV universal: qué TV acepta CASTV (en prueba, 15 dic)
«Elegir TV» es una **lista única**: una fila por TV, con el **camino** que CASTV usa para ella (DLNA, Roku, Chromecast, LG, Samsung, Navegador o AirPlay) y lo que puede hacer. «Buscar TV nueva» usa SSDP, mDNS y una sonda de puertos a la vez. Mantén pulsada una fila para **«Probar esta TV»** (informe copiable) u olvidarla. Todo es red local; nada se envía fuera de casa.

| TV | Camino | Qué manda | Estado |
| --- | --- | --- | --- |
| Hisense Vidaa, JVC, TCL y otras con DLNA | DLNA / UPnP | música, video, fotos, canales en vivo, espejo, pausa, saltar y volumen | probado en Hisense Vidaa y TCL |
| Roku | Receptor CASTV (ver abajo) | música, video, fotos, enlaces, canales en vivo y espejo | probado música, video y espejo en un Hisense Roku |
| Chromecast y Google TV | Google Cast (SDK oficial) | música, video, fotos, canales en vivo, espejo, subtítulos y carátula | en prueba (necesita Google Play Services) |
| LG webOS y Samsung Tizen | Emparejamiento + reproductor web | lo que acepte su navegador (MP4 H.264 y HLS) | en prueba |
| Fire TV y cualquier TV con navegador | Reproductor web en su navegador | lo mismo; se abre con el QR o escribiendo la dirección | en prueba |
| Apple TV y TV con AirPlay | ninguno | nada | **no se envía a propósito** |

- **Reproductor web:** la TV abre una página que sirve el teléfono (`/tv`) y obedece pausa, saltar y volumen. Algunos navegadores de TV piden pulsar OK una vez; .mkv y otros formatos raros avisan antes de enviar y ofrecen «Convertir y enviar».
- **Fire TV:** CASTV no puede abrir Silk por sí sola; abre Silk en la Fire TV y escribe la dirección de «Abrir el reproductor web (QR)».
- **AirPlay:** es un protocolo cerrado de Apple y CASTV no copia protocolos cerrados ni se salta su cifrado. Una TV de otra marca con AirPlay casi siempre tiene navegador o DLNA: el aviso de la fila ofrece pasarla al camino «Navegador».
- **Sin maquillar:** el contenido con DRM no se envía a ninguna TV; cada TV acepta formatos distintos; el volumen del reproductor web es el de la página, no el de la TV. Solo se probó con las marcas de la tabla marcadas como probadas; el resto queda «en prueba» hasta que alguien con esa TV lo confirme.
- **Probar una TV nueva:** (1) «Elegir TV» › «Buscar TV nueva» y mira el camino de la fila; (2) mantenla pulsada › «Probar esta TV» y copia el informe; (3) envía una canción, un video MP4 y una foto; (4) si falla, pasa el registro (Ajustes › Avanzado › «Ver registro») con las líneas `TV LISTA`, `CAST`, `WEB` o `TV PRUEBA`.

### Roku: receptor CASTV (en prueba, 14 dic)
El Roku no recibe enlaces por DLNA, así que CASTV trae un **canal receptor propio** (carpeta `roku-receptor/`) que se instala una sola vez en el Roku. Con él instalado, desde CASTV puedes mandar al Roku **música, videos, fotos, enlaces de internet compatibles, canales en vivo (HLS) y Duplicar pantalla**, y cambiar de contenido sin salir del canal. Pausa, seguir y detener funcionan desde CASTV y desde el mando del Roku. *(ROKU-RECEPTOR-1 a 5b)*
- **Instalar (una vez por Roku):** (1) en el Roku, activa el modo desarrollador (Ajustes › Sistema › Ajustes avanzados del sistema › Opciones de desarrollador) y pon tu propia clave; CASTV nunca la pide ni la guarda. (2) En CASTV, «Barrer la red» › tu Roku › **«Instalar receptor CASTV»** › «Guardar zip» (queda en `Descargas/CASTV`). (3) «Abrir página» (la dirección del Roku, usuario `rokudev`) y sube ese zip. (4) «Comprobar»: la ficha dice «instalado».
- **Sin receptor** todo sigue como antes: CASTV abre Roku Media Player y enciende su servidor DLNA para que elijas el contenido en la pantalla del Roku.
- **Límites:** solo red local (teléfono y Roku en el mismo Wi-Fi); Duplicar pantalla al Roku sale con unos segundos de retraso (HLS); no se envía contenido con DRM (usa Duplicar pantalla o la app del TV); sin salto a un punto del video; si se desactiva el modo desarrollador o se restaura el TV, el receptor se pierde y CASTV ofrece reinstalarlo. El receptor no está en la tienda de Roku.
- **Probarlo sin la app:** `roku-receptor/tools/prueba.py`.

### Canales en vivo (listas M3U)
- Abre **listas M3U** por enlace o archivo, con un **catálogo** de listas públicas ya incluido (iptv-org) y regiones.
- Listas **Xtream** con usuario y clave, y listas que llegan desde otro dispositivo por **código QR**.
- **Favoritos** con grupos propios, notas, orden a mano, importar y exportar `.m3u`, y accesos directos en la pantalla de inicio.
- **Guía de programación** (XMLTV): qué dan ahora y después, y avisos para un programa a su hora.
- Buscador en todas tus listas, dictado por voz, chips de ánimo (Relajarme, Cine y series, Deportes, etc.).
- Los canales en vivo se **recuperan solos** si el origen se corta, y la app busca **otra fuente** del mismo canal si uno falla.
- ⏮ ⏭ cambian de canal, en el TV y en el teléfono.
- **Grabar** un canal, en el momento o a una hora, y convertir las grabaciones a MP4 («Mis grabaciones»).

### Navegador y envíos a la TV
- **Navegador propio** (en la barra de abajo; ⋮ › *Nueva pestaña privada* no deja nada en los historiales).
- **Enviar al TV desde el navegador** (⋮ › «Enviar al TV»): detecta el video de la página (archivos `.mp4`, listas HLS y pedidos de video sin extensión) y lo manda a la TV con el teléfono libre. Ignora las piezas sueltas y la publicidad, y repite al servidor del video las cabeceras del navegador (`Referer`, `User-Agent` y cookies del mismo sitio). *En prueba: la detección más amplia y las cabeceras (NAV-TV-2 y NAV-TV-3a).* **Límite:** no se puede enviar lo que va cifrado o con DRM (Mega, YouTube, Netflix…).
- **HLS en trozos fMP4** (por ejemplo Voe en monoschinos.st): el teléfono los convierte al vuelo a MPEG-TS, que es lo que acepta la TV. Solo video **H.264 con audio AAC**; sin DRM. *En prueba (NAV-TV-3b).*
- **Diagnóstico del MP4:** al enviar un MP4 por enlace, el registro (`/log`) anota el códec real del video y del audio, para saber por qué una TV lo rechaza. *En prueba (NAV-TV-3c).*
- **Últimos envíos a la TV** (Más › «Últimos envíos a la TV»): lo último que la TV aceptó (10 enlaces y 5 archivos del teléfono); tocar uno lo **vuelve a enviar**. No entra en el respaldo y el modo incógnito no lo anota. *En prueba (ENVIOS-TV-1).*
- **Cola para la TV** («➕ Armar cola» dentro de «Últimos envíos a la TV»): varios enlaces seguidos; al terminar uno pasa solo al siguiente. **Límite:** un video de menos de 30 s no avanza solo (se toma como un fallo). Para archivos del teléfono ya existe la **cola de reproducción**. *En prueba (COLA-TV-1).*

### Radio y Podcasts
- **Radio** (Más › Internet y equipos): busca emisoras por nombre, género o país, las más escuchadas, **Mis radios** (☆/★ favoritas, entran en el respaldo) y «qué suena ahora» al mantener pulsada una emisora.
- **Podcasts:** añade uno pegando el RSS o buscándolo en un catálogo abierto, mira los **más escuchados**, descarga episodios, sigue donde lo dejaste y recuerda la velocidad. Todo suena en el teléfono o en la TV, según la salida.

### Mis equipos, Duplicar pantalla y Cámaras
- **Mis equipos** (Más › Mis dispositivos): entra a tu PC u otros equipos por **FTP** o por **carpeta compartida de Windows (SMB)**, baja y sube varios archivos o carpetas en segundo plano (con aviso y «Cancelar») y **enciende el equipo** con Wake-on-LAN. Tocar un video o audio lo manda a la TV sin copiarlo. **Compartir con PC** hace lo contrario: el teléfono ofrece sus archivos por FTP.
- **Duplicar pantalla** (Más › Reproducir y TV): muestra la pantalla del teléfono en la TV, a 480p, 720p o 1080p, con sonido en Android 10 o superior y con algo de retraso (al Roku, con su receptor, por HLS). También hay un mosaico en los ajustes rápidos.
- **Cámaras:** el directo de las cámaras de tu red, con «📷 Foto» (JPG en `Descargas/CASTV/Fotos de cámaras`). Mandar el directo a la TV con «📺 TV» está *en prueba* (CAMARAS-TV-1).

### Novedades en prueba (12 a 14 dic)
Todo esto ya está en el código y compila, pero falta probarlo en el teléfono y en la TV:
- **Tu biblioteca en la TV** (Ajustes › Red › «Mostrar mi biblioteca en la TV»): la TV ve «CASTV» en «Compartir contenido» con tus videos (recientes y por carpeta) y tu música (artistas, álbumes y pistas), con miniaturas y carátulas. Apagado por defecto, se apaga solo a las 4 horas y solo contesta a las TVs elegidas. *(DLNA-1)*
- **Modo fiesta** (Más › «Modo fiesta»): los invitados añaden canciones MP3 desde su celular con un QR y una clave; con «Con letra en la TV» la TV muestra la letra `.lrc` grande, lo que sigue y el QR. *(FIESTA-27)*
- **Mando web** (Ajustes › Red): apagado por defecto; QR y clave de 6 dígitos de un solo uso (caduca a los 10 minutos) para usar un mando desde el navegador de otro celular. *(MANDO-WEB-1)*
- **Más video de internet en la TV:** si la TV rechaza un enlace, la app prueba directo y ofrece convertirlo a H.264 + AAC; los `.mkv` y `.webm` con H.264 pasan a MP4 sin recodificar; los enlaces **DASH** (`.mpd`) sin DRM se envían hasta 1080p; el Navegador detecta más reproductores incrustados. *(COMPAT-INTERNET)*
- **Subtítulos en la TV:** el video lleva su subtítulo y, si la TV no lo muestra, se ofrece **quemarlo** en una copia (videos del teléfono y enlaces de internet). *(TV-SUBS)*
- **Semáforo de compatibilidad:** antes de enviar un MP4 por enlace avisa si es H.265, AV1, VP9, 10 bits, más de Full HD o con audio AC-3/DTS/Opus/FLAC. Nunca bloquea. *(SEMAFORO)*
- **Calidad en TV «Automática»** (Ajustes › Emisión al TV): elige la calidad de un canal en vivo según la red de casa, que mide el **medidor de red**. *(CALIDAD-2, MEDIDOR-RED-1)*
- **Compartir › «Enviar a la TV (CASTV)»:** desde cualquier app, manda un enlace directo a la TV sin menú. *(SHARE-IN-2)*
- **Automatizaciones, Guardián de batería y calor** (Ajustes › Red) y **«Ajustar el audio en la TV…»** (mantener pulsado un canal, de −2000 a +2000 ms). *(AUTOMAT-28, GUARDIAN-26b, DESFASE-26a)*
- **Carátula con fondo desenfocado** (Ajustes › Interfaz). *(ARTE-DESENF-1)*
- **Canal de actualizaciones** (Ajustes › Actualizaciones): «Estable» (por defecto) o «Último parche», que ofrece cada build de `main` como build de prueba. *(ACTUALIZACIONES-1)*

### Taller
Una pestaña para trabajar con tus archivos, sin salir de la app, con todo lo de editar o alterar en un lugar visible:
- **Video:** cortar, dividir, **unir** (con fundido entre clips), quitar tramos, reducir el peso, quitar el audio, girar, color, **texto y logo** sobre el video, fundidos, música y volumen, video a **GIF**, video a fotos y «foto de este momento».
- **Audio:** cortar (con fundidos), cambiar la velocidad, quitar silencios y **convertir** a MP3 (128 a 320 kbps), M4A, WAV y MP4. También descarga un enlace como MP3.
- **Imágenes:** editor con deshacer y rehacer, recorte con enderezado, filtros, dibujo, formas, texto y zonas ocultas; **collage**, **marca de agua**, reducir fotos y fotos a PDF.
Muestra el peso de cada proyecto, permite renombrar, compartir varios a la vez y eliminar.

### Apariencia
- **Temas** de fábrica (CASTV, Cine, Neón, Cassette, Papel, Quisqueya y siete de anime), **«Mis temas»** con editor, compartir e importar por código.
- **Color de acento** a elegir, incluido un **hex exacto**, con aviso si se lee poco; fondos oscuros, ilustrados o una **imagen propia** con desenfoque; «Mis fondos» guarda varias imágenes y puede cambiar de fondo cada día.
- **Tema automático por hora**, formas, tamaño de texto, filas compactas, iconos y barra inferior configurables.

### Desarrollo (diagnóstico)
En **Ajustes › Avanzado › Desarrollo**, con cuatro pestañas:
- **Registro** en vivo, con filtros y buscador.
- **Red y TVs:** barrido de la red local, ficha y prueba de cada TV.
- **Servidor:** TV elegida, IP, puerto y protección, y **Cierres inesperados** (por qué se cerró sola la app, con las claves tapadas; en Android 11 o superior suma los cierres que anota el sistema). *En prueba (CRASH-1).*
- **Herramientas:** copiar o compartir el informe completo, limpiar el registro y pruebas de IA.

### Datos y seguridad
- **Servidor protegido:** por defecto solo el propio teléfono y la TV elegida pueden pedirle videos y canales.
- **Respaldo** completo en JSON (manual y automático diario), enviable a otro teléfono por QR. El respaldo no lleva claves en claro.
- **Bloqueo con PIN** para los canales en vivo, **modo incógnito** y **registro de diagnóstico** (`/log`) que oculta claves.
- **Actualizaciones desde la app:** Ajustes › Actualizaciones descarga el último Release y comprueba su firma.

## Requisitos

| Qué                 | Detalle                                                            |
| ------------------- | ------------------------------------------------------------------ |
| Teléfono            | Android 7.0 o superior (minSdk 24)                                 |
| TV                  | Con DLNA / UPnP (AVTransport) activado                             |
| Red                 | Teléfono y TV en la **misma red Wi-Fi**                            |
| Formatos para el TV | **mp3** para música y **mp4 (video H.264 + audio AAC)** para video |

Los demás formatos (`.opus`, `.m4a`, `.mkv`, `.flac`, etc.) muchos TV no los leen. La app los **salta** cuando envía al TV; puedes convertirlos (ver más abajo) o usar el Taller. Los canales en vivo se preparan solos para el TV.

---

## Instalar (solo usar la app)

### Opción A: descargar desde Releases (la más fácil)

1. En este repositorio entra a **Releases** (columna derecha, o la pestaña "Releases").
2. Descarga el archivo `CASTV-v….apk` de la versión más reciente.
3. Ábrelo en el teléfono. Si Android lo pide, permite **instalar apps de origen desconocido** para tu navegador o gestor de archivos.
4. Abre CASTV y acepta los permisos de **archivos/multimedia** y **notificaciones**.

Una vez instalada, la app te avisa cuando hay una versión nueva y se actualiza desde **Ajustes › Actualizaciones**. Instala siempre desde Releases (firmados): un APK de otra fuente puede estar firmado distinto y no dejará actualizar encima.

### Opción B: probar el último build de `main`

Cada subida a `main` publica un Release `build-<número>` marcado como **Pre-release** con su APK. Úsalo solo para probar lo más nuevo; la app no los ofrece como actualización salvo que elijas el canal «Último parche» (Ajustes › Actualizaciones).

---

## Usar la app

1. Conecta el teléfono y el TV a la misma Wi-Fi y enciende el TV (si solo vas a usar el teléfono, no hace falta el TV).
2. Pasa la salida a **TV**: la app busca los TV de tu Wi-Fi.
3. Toca un video, una canción o un canal, elige el TV y aparece "Reproduciendo en el TV".
4. Controla con la barra inferior, la notificación, la pantalla de bloqueo o el widget.
5. Para ver o escuchar en el propio teléfono, toca el icono de salida (TV / teléfono).
6. Para eliminar: mantén pulsada una fila, marca las que quieras y toca **Eliminar** (o usa ⋮ en una fila).

Mantén la app abierta o en segundo plano mientras reproduces: el teléfono funciona como servidor del archivo.

Al abrir la app por primera vez sale una guía de 3 pantallas; después la encuentras en **Más › Guía de inicio**.

---

## Construir el proyecto (compilar tú mismo)

### Opción 1: con GitHub Actions (la más fácil, sin PC)

1. Haz un **fork** de este repositorio, o sube el código a uno tuyo.
2. Cada vez que subes cambios a la rama `main`, el workflow `.github/workflows/build.yml` pasa las pruebas automáticas y compila el APK.
3. Descarga el resultado en **Releases** (Pre-release `build-<número>`), o en **Actions → último run**.

También puedes lanzar la compilación a mano desde **Actions → Build CASTV APK → Run workflow**.

> El APK firmado de los Releases `v*` usa la clave del autor, guardada en GitHub Secrets. Si haces un fork, tus builds saldrán con tu propia clave (o sin firmar).

### Opción 2: Android Studio (PC)

1. Instala Android Studio (con JDK 17).
2. `File → Open` y selecciona la carpeta del proyecto.
3. Espera a que termine el *Gradle sync*.
4. Conecta el teléfono con depuración USB y pulsa **Run**, o usa `Build → Build APK(s)`.

### Opción 3: línea de comandos

Requiere **JDK 17** y el **Android SDK** (plataforma 34) con `ANDROID_HOME` configurado.

```
git clone https://github.com/arieleljefe/castv-app.git
cd castv-app
chmod +x gradlew
./gradlew assembleDebug
```

El APK queda en `app/build/outputs/apk/debug/app-debug.apk`. Para correr las pruebas: `./gradlew testDebugUnitTest`.

### Pruebas automáticas

Antes de compilar, GitHub Actions corre las pruebas de `app/src/test/java/com/castv/app/`: lectura de listas M3U y Xtream, respaldo, códigos QR, guía de programación, registro que oculta claves, protección del servidor, Wake-on-LAN, FTP y SMB, y el control de la TV. Se añadieron pruebas de la **conversión fMP4→TS**, de las **cabeceras del navegador** y del **registro de cierres inesperados** (en prueba). Si una falla, el build se detiene antes de crear el APK. En local: `./gradlew testDebugUnitTest`.

### Versiones del proyecto

- Android Gradle Plugin 8.2.0, Kotlin 1.9.22, Gradle 8.5
- compileSdk / targetSdk 34, minSdk 24
- Dependencias: AndroidX (core, appcompat, media, constraintlayout), Material Components y [NanoHTTPD](https://github.com/NanoHttpd/nanohttpd) 2.3.1
- También: [ZXing](https://github.com/zxing/zxing) 3.5.3 (código QR) y AndroidX Media3 1.3.1 (`transformer`, `effect` y `common`; recodificar y reducir videos)
- También: AndroidX WebKit 1.9.0 (guion del Navegador que detecta videos), jcifs-ng (carpetas compartidas de Windows) y libvlc (directo de las cámaras)
- Código nativo en C++17 (CMake 3.22.1): Whisper (subtítulos con IA) y LAME 3.100 (convertir un video a MP3). El APK solo incluye `arm64-v8a` (teléfonos Android de 64 bits)

---

## Subir tus cambios desde Termux (flujo del autor)

```
cd ~/castv-nuevo/castv-fresh
git add -A
git commit -m "Descripción del cambio"
git push origin main
```

Al subir a `main`, GitHub pasa las pruebas y compila el APK nuevo automáticamente.

### Publicar una versión (Release)

Al subir una **etiqueta** que empiece con `v`, GitHub compila el APK firmado y lo publica solo en **Releases**:

```
git tag v<N>
git push origin v<N>
```

(Usa un número nuevo en cada versión: `git fetch --tags origin && git tag --list 'v[0-9]*' | sort -V | tail -3` muestra las últimas. La app solo ve como actualización estable las etiquetas que empiezan con `v`. El texto del Release lo genera GitHub con los cambios desde la etiqueta anterior.)

---

## Cómo funciona por dentro

1. **Descubrimiento:** la app manda un mensaje SSDP `M-SEARCH` y lee la descripción UPnP del TV para obtener la ruta de control de `AVTransport`.
2. **Servidor:** levanta un servidor HTTP propio en un **puerto libre entre 8000 y 8010** que sirve los archivos con soporte de `Range` (206) y `HEAD`, y los canales en vivo como un flujo continuo. Un HLS en trozos fMP4 se convierte a MPEG-TS en el teléfono antes de entregarlo (en prueba).
3. **Envío:** manda al TV las órdenes SOAP `Stop`, `SetAVTransportURI` y `Play` con la URL del servidor del teléfono.
4. **Control:** consulta posición y estado del TV (`GetPositionInfo`, `GetTransportInfo`) y envía `Pause`, `Play`, `Seek` y volumen (`RenderingControl`).
5. **Al revés (en prueba):** si lo activas, el teléfono también se anuncia como servidor de medios (SSDP, `ContentDirectory`) y la TV navega tu biblioteca desde su propio menú.
6. **Roku (en prueba):** con el receptor instalado, el teléfono llama al Roku por ECP (`POST /launch/dev?contentId=…&mediaType=…`) y el canal reproduce la URL local; canales en vivo y espejo salen como lista HLS (`/relay/<enlace>.m3u8`, `/mirror/pantalla.m3u8`).

El código está dividido en muchos archivos pequeños (`MainActivity.kt` ya no pasa de unas 7.100 líneas). El mapa completo del código (qué hace cada archivo) está en [`MAPA.md`](MAPA.md). Los términos que usa la app en pantalla están en [`VOCABULARIO.md`](VOCABULARIO.md).

### Documentos del proyecto

| Archivo                   | Qué es                                                   |
| ------------------------- | -------------------------------------------------------- |
| `CHANGELOG.md`            | Estado actual y reglas de trabajo                        |
| `HISTORIAL.md`            | Lo ya probado y confirmado, una línea por cambio         |
| `CHANGELOG_ARCHIVO.md` y `CHANGELOG_REFERENCIA.md` | Notas antiguas y de consulta |
| `MAPA.md`                 | Arquitectura del código                                  |
| `VOCABULARIO.md`          | Términos de la app                                       |
| `roku-receptor/`          | Canal receptor para Roku (BrightScript) y su guía de prueba |
| `PENDIENTES.md`           | Lo que falta por probar o por hacer                      |

---

## Problemas frecuentes

### El TV dice "Archivo no compatible"

1. **Puerto.** La app usa el primer puerto libre entre 8000 y 8010; míralo en Ajustes › Avanzado › Desarrollo › Servidor.

2. **Formato.** Para el TV usa mp3 o mp4 (H.264 + AAC). Comprueba un archivo:

   ```
   ffprobe -v error -show_entries stream=codec_type,codec_name -of csv=p=0 "archivo.mp4"
   ```

3. Audios de WhatsApp (`.opus`, `.m4a`): conviértelos a mp3 (o usa el **Taller**).

   ```
   ffmpeg -i "audio.opus" -c:a libmp3lame -q:a 2 "audio.mp3"
   ```

   Video H.265 a H.264:

   ```
   ffmpeg -i "entrada.mp4" -c:v libx264 -c:a aac "salida.mp4"
   ```

### "Error al enviar al TV"

- Comprueba que teléfono y TV están en la misma red y el TV está encendido.
- Toca **Más › Elegir TV** › **Buscar TV nueva**.
- Genera el **informe de diagnóstico** (Más › Informe de diagnóstico) o mira el registro (siguiente sección).

### Un canal en vivo se corta

La app reintenta sola y busca otra fuente del mismo canal. Si pasa seguido, mantén pulsado el canal › **Buscar otra fuente**, o pon **Calidad en TV** en Baja (Ajustes › Emisión al TV).

### Ver el registro de depuración

Lo más fácil es **Ajustes › Avanzado › Desarrollo › Registro**, dentro de la app. También con la app abierta, desde Termux (cambia `8000` si la app usa otro puerto de 8000 a 8010):

```
curl -s http://127.0.0.1:8000/log                # ver todo
curl -s "http://127.0.0.1:8000/log?clear"        # limpiar
```

Muestra cada orden enviada al TV con su respuesta, la URL del archivo y cada petición que el TV le hace al teléfono. Las claves y los tokens salen ocultos.

### El build de GitHub Actions falla

Descarga los logs del run fallido y busca líneas que empiecen con `e: file://`: indican el archivo y la línea del error de Kotlin. Si falla una prueba automática, el build se detiene antes de crear el APK.

---

## Contribuir

Los *issues* y *pull requests* son bienvenidos. Si reportas un problema, incluye el modelo del TV, la versión de Android, la versión de CASTV (Acerca de) y el informe de diagnóstico de la app (Más › Informe de diagnóstico).

## Licencia

Las librerías de terceros (por ejemplo `whisper.cpp`) conservan sus propias licencias.

Todos los derechos reservados © Ariel De Jesus Bueno. El código está a la vista, pero no se concede permiso para copiarlo, modificarlo ni redistribuirlo sin autorización del autor. Si más adelante quieres que otros puedan reutilizarlo, añade un archivo `LICENSE` (por ejemplo MIT) y cambia esta sección.
