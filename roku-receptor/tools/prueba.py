#!/usr/bin/env python3
"""Prueba del receptor CASTV sin tocar la app.
Uso: python prueba.py IP_DEL_ROKU
Sirve SOLO ~/storage/downloads/prueba_roku mientras está abierto."""
import os, shutil, socket, sys, threading
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import quote, urlencode
from urllib.request import urlopen

CARPETA = os.path.expanduser("~/storage/downloads/prueba_roku")
PUERTO = 8099
TIPOS = {"mp4": "video", "mkv": "video", "mp3": "audio", "m4a": "audio",
         "jpg": "photo", "jpeg": "photo", "png": "photo"}


class Servidor(SimpleHTTPRequestHandler):
    """Como SimpleHTTPRequestHandler, pero con Range (lo pide el Roku)."""

    def log_message(self, formato, *args):
        pass

    def list_directory(self, path):
        self.send_error(404)

    def send_head(self):
        self.resto = None
        ruta = self.translate_path(self.path)
        rango = self.headers.get("Range", "")
        if not rango.startswith("bytes=") or not os.path.isfile(ruta):
            return super().send_head()
        total = os.path.getsize(ruta)
        try:
            a, b = rango[6:].split(",")[0].split("-")
            ini = int(a) if a else max(0, total - int(b))
            fin = min(int(b), total - 1) if a and b else total - 1
        except ValueError:
            return super().send_head()
        if ini > fin:
            self.send_error(416)
            return None
        f = open(ruta, "rb")
        f.seek(ini)
        self.resto = fin - ini + 1
        self.send_response(206)
        self.send_header("Content-Type", self.guess_type(ruta))
        self.send_header("Content-Range", f"bytes {ini}-{fin}/{total}")
        self.send_header("Content-Length", str(self.resto))
        self.send_header("Accept-Ranges", "bytes")
        self.end_headers()
        return f

    def copyfile(self, origen, destino):
        try:
            if self.resto is None:
                shutil.copyfileobj(origen, destino)
                return
            while self.resto > 0:
                trozo = origen.read(min(65536, self.resto))
                if not trozo:
                    break
                destino.write(trozo)
                self.resto -= len(trozo)
        except (BrokenPipeError, ConnectionResetError):
            pass


def main():
    if len(sys.argv) != 2:
        sys.exit("Uso: python prueba.py IP_DEL_ROKU")
    roku = sys.argv[1]
    os.makedirs(CARPETA, exist_ok=True)
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.connect((roku, 8060))
    mi_ip = s.getsockname()[0]
    s.close()
    srv = ThreadingHTTPServer((mi_ip, PUERTO), partial(Servidor, directory=CARPETA))
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    ruta = "launch/dev"
    while True:
        archivos = sorted(x for x in os.listdir(CARPETA)
                          if x.rsplit(".", 1)[-1].lower() in TIPOS)
        print(f"\nCarpeta: {CARPETA}")
        for i, x in enumerate(archivos, 1):
            print(f" {i}. {x}")
        r = input("Número, enlace http://, Enter = releer, a = reabrir canal, s = salir: ").strip()
        if r == "s":
            break
        if r == "a":
            ruta = "launch/dev"
            continue
        if r.startswith("http"):
            enlace, tipo, nombre = r, "video", "Enlace"
        elif r.isdigit() and 0 < int(r) <= len(archivos):
            nombre = archivos[int(r) - 1]
            tipo = TIPOS[nombre.rsplit(".", 1)[-1].lower()]
            enlace = f"http://{mi_ip}:{PUERTO}/{quote(nombre)}"
        else:
            continue
        datos = urlencode({"contentId": enlace, "mediaType": tipo, "title": nombre})
        try:
            with urlopen(f"http://{roku}:8060/{ruta}?{datos}", data=b"", timeout=8) as resp:
                print(f"Roku: código {resp.status} ({ruta})")
            ruta = "input"
        except Exception as e:
            print(f"El Roku no aceptó la orden: {e}")
            ruta = "launch/dev"
    srv.shutdown()


if __name__ == "__main__":
    main()
