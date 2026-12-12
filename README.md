# CASTV

Reproductor para Android que **envía tus videos, tu música y tus canales en vivo al TV por la red Wi-Fi** (DLNA/UPnP). Elige algo en el teléfono y suena o se ve en la tele, con controles en el teléfono, en la notificación, en la pantalla de bloqueo y en un widget de inicio. También reproduce todo en el propio teléfono.

Creado por **Ariel De Jesus Bueno**.

> Estado: última versión publicada **3.90**. Lo marcado **«en prueba»** en esta página ya está en el código, pero aún no se confirmó en el teléfono ni llegó a un Release. Probada con un Samsung Galaxy S21 Ultra, un TV JVC (Vidaa) y equipos DLNA de Windows (Reproductor de Windows Media). Si tu TV usa otro sistema, puede que algún detalle cambie (ver [Problemas frecuentes](#problemas-frecuentes)).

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

### Canales en vivo (listas M3U)
- Abre **listas M3U** por enlace o archivo, con un **catálogo** de listas públicas ya incluido (iptv-org) y regiones.
- Listas **Xtream** con usuario y clave, y listas que llegan desde otro dispositivo por **código QR**.
- **Favoritos** con grupos propios, notas, orden a mano, importar y exportar `.m3u`, y accesos directos en la pantalla de inicio.
- **Guía de programación** (XMLTV): qué dan ahora y después, y avisos para un programa a su hora.
- Buscador en todas tus listas, dictado por voz, chips de ánimo (Relajarme, Cine y series, Deportes, etc.).
- Los canales en vivo se **recuperan solos** si el origen se corta, y la app busca **otra fuente** del mismo canal si uno falla.
- ⏮ ⏭ cambian de canal, en el TV y en el teléfono.
- **Grabar** un canal, en el momento o a una hora.

### Navegador y envíos a la TV
- **Navegador propio** (Más › Navegador, y *Navegación privada* aparte, que no deja nada en los historiales).
- **Enviar al TV desde el navegador** (⋮ › «Enviar al TV»): detecta el video de la página (archivos `.mp4`, listas HLS y pedidos de video sin extensión) y lo manda a la TV con el teléfono libre. Ignora las piezas sueltas y la publicidad, y repite al servidor del video las cabeceras del navegador (`Referer`, `User-Agent` y cookies del mismo sitio). *En prueba: la detección más amplia y las cabeceras (NAV-TV-2 y NAV-TV-3a).* **Límite:** no se puede enviar lo que va cifrado o con DRM (Mega, YouTube, Netflix…).
- **HLS en trozos fMP4** (por ejemplo Voe en monoschinos.st): el teléfono los convierte al vuelo a MPEG-TS, que es lo que acepta la TV. Solo video **H.264 con audio AAC**; sin DRM. *En prueba (NAV-TV-3b).*
- **Diagnóstico del MP4:** al enviar un MP4 por enlace, el registro (`/log`) anota el códec real del video y del audio, para saber por qué una TV lo rechaza. *En prueba (NAV-TV-3c).*
- **Últimos envíos a la TV** (Más › «Últimos envíos a la TV»): lo último que la TV aceptó (10 enlaces y 5 archivos del teléfono); tocar uno lo **vuelve a enviar**. No entra en el respaldo y el modo incógnito no lo anota. *En prueba (ENVIOS-TV-1).*
- **Cola para la TV** («➕ Armar cola» dentro de «Últimos envíos a la TV»): varios enlaces seguidos; al terminar uno pasa solo al siguiente. **Límite:** un video de menos de 30 s no avanza solo (se toma como un fallo). Para archivos del teléfono ya existe la **cola de reproducción**. *En prueba (COLA-TV-1).*

### Taller
Una pestaña para trabajar con tus archivos, sin salir de la app: **cortar, dividir, unir, reducir el peso, quitar el audio, convertir a MP3** y descargar un enlace como MP3. Muestra el peso de cada proyecto, permite renombrar, compartir varios a la vez y eliminar.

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

Cada subida a `main` publica un Release `build-<número>` marcado como **Pre-release** con su APK. Úsalo solo para probar lo más nuevo; la app no los ofrece como actualización.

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
git tag v3.91
git push origin v3.91
```

(Usa un número nuevo en cada versión: las publicadas llegan hasta `v3.90`, y `git ls-remote --tags origin` muestra la última. La app solo ve como actualización las etiquetas que empiezan con `v`.)

---

## Cómo funciona por dentro

1. **Descubrimiento:** la app manda un mensaje SSDP `M-SEARCH` y lee la descripción UPnP del TV para obtener la ruta de control de `AVTransport`.
2. **Servidor:** levanta un servidor HTTP propio en un **puerto libre entre 8000 y 8010** que sirve los archivos con soporte de `Range` (206) y `HEAD`, y los canales en vivo como un flujo continuo. Un HLS en trozos fMP4 se convierte a MPEG-TS en el teléfono antes de entregarlo (en prueba).
3. **Envío:** manda al TV las órdenes SOAP `Stop`, `SetAVTransportURI` y `Play` con la URL del servidor del teléfono.
4. **Control:** consulta posición y estado del TV (`GetPositionInfo`, `GetTransportInfo`) y envía `Pause`, `Play`, `Seek` y volumen (`RenderingControl`).

El mapa completo del código (qué hace cada archivo) está en [`MAPA.md`](MAPA.md). Los términos que usa la app en pantalla están en [`VOCABULARIO.md`](VOCABULARIO.md).

### Documentos del proyecto

| Archivo                   | Qué es                                                   |
| ------------------------- | -------------------------------------------------------- |
| `CHANGELOG.md`            | Estado actual y reglas de trabajo                        |
| `HISTORIAL.md`            | Lo ya probado y confirmado, una línea por cambio         |
| `CHANGELOG_ARCHIVO.md` y `CHANGELOG_REFERENCIA.md` | Notas antiguas y de consulta |
| `MAPA.md`                 | Arquitectura del código                                  |
| `VOCABULARIO.md`          | Términos de la app                                       |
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
