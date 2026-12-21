sub init()
    m.fondo = m.top.findNode("fondo")
    m.video = m.top.findNode("video")
    m.audio = m.top.findNode("audio")
    m.foto = m.top.findNode("foto")
    m.caratula = m.top.findNode("caratula")
    m.titulo = m.top.findNode("titulo")
    m.estado = m.top.findNode("estado")
    m.limite = m.top.findNode("limite")
    m.modo = ""
    m.video.observeField("state", "alEstadoVideo")
    m.audio.observeField("state", "alEstadoAudio")
    m.foto.observeField("loadStatus", "alEstadoFoto")
    m.limite.observeField("fire", "alLimite")
    m.notaFin = m.top.findNode("notaFin")
    m.notaFin.observeField("fire", "quitaNota")
    espera("")
end sub

' Lee un parametro de la orden como texto ("" si no viene)
function dato(o as Object, clave as String) as String
    v = o[clave]
    if v = invalid then return ""
    return v.toStr()
end function

sub alOrden()
    o = m.top.orden
    if o = invalid then return
    texto = dato(o, "aviso")
    if texto <> ""
        m.top.findNode("nota").text = texto
        m.top.findNode("notaFondo").visible = true
        m.notaFin.control = "stop"
        m.notaFin.control = "start"
        return
    end if
    enlace = dato(o, "contentId")
    if enlace = "" then enlace = dato(o, "url")
    if enlace = "" then return

    tipo = LCase(dato(o, "mediaType"))
    if tipo = "" then tipo = "video"
    nombre = dato(o, "title")
    arte = dato(o, "art")
    formato = LCase(dato(o, "format"))
    inicio = segundoInicio(dato(o, "start"))

    limpiar()
    if not esLocal(enlace)
        espera("Solo acepto contenido de tu red local.")
        return
    end if

    m.titulo.text = nombre
    if tipo = "photo"
        m.modo = "foto"
        m.estado.text = "Cargando foto..."
        m.limite.control = "start"
        m.foto.uri = enlace
    else if tipo = "audio"
        m.modo = "audio"
        if arte <> ""
            if esLocal(arte)
                m.caratula.uri = arte
                m.caratula.visible = true
            end if
        end if
        m.estado.text = "Cargando..."
        m.limite.control = "start"
        m.audio.content = contenido(enlace, nombre, formato, false, inicio)
        m.audio.control = "play"
    else if tipo = "video" or tipo = "live" or tipo = "mirror"
        enVivo = (tipo <> "video")
        if formato = "" then formato = deducir(enlace)
        if formato = "" and enVivo then formato = "hls"
        if formato = "ts"
            espera("No pude reproducir este formato (TS suelto).")
            return
        end if
        m.modo = "video"
        m.estado.text = "Cargando..."
        m.limite.control = "start"
        m.video.content = contenido(enlace, nombre, formato, enVivo, inicio)
        m.video.visible = true
        m.video.setFocus(true)
        m.video.control = "play"
    else
        espera("No conozco ese tipo de contenido.")
    end if
    print "CASTV orden tipo="; tipo; " formato="; formato; " inicio="; inicio
end sub

' TRASPASO-TV-1: segundo desde el que arrancar (0 si no viene o no es un numero razonable, hasta 3 dias)
function segundoInicio(texto as String) as Integer
    if texto = "" then return 0
    patron = CreateObject("roRegex", "^[0-9]{1,6}$", "")
    if not patron.IsMatch(texto) then return 0
    n = Val(texto, 10)
    if n < 1 or n > 259200 then return 0
    return n
end function

function contenido(enlace as String, nombre as String, formato as String, enVivo as Boolean, inicio as Integer) as Object
    c = CreateObject("roSGNode", "ContentNode")
    c.url = enlace
    c.title = nombre
    f = formato
    if f = "" then f = deducir(enlace)
    if f <> "" then c.streamFormat = f
    if enVivo then c.live = true
    if inicio > 0 and not enVivo then c.PlayStart = inicio
    return c
end function

function deducir(enlace as String) as String
    limpio = LCase(enlace)
    corte = Instr(1, limpio, "?")
    if corte > 0 then limpio = Left(limpio, corte - 1)
    partes = limpio.Split(".")
    ext = partes[partes.Count() - 1]
    if ext = "m3u8" then return "hls"
    if ext = "mpd" then return "dash"
    if ext = "mp4" or ext = "m4v" or ext = "mov" or ext = "m4a" then return "mp4"
    if ext = "mkv" then return "mkv"
    if ext = "mp3" then return "mp3"
    if ext = "ts" then return "ts"
    return ""
end function

' Solo http:// hacia direcciones privadas (10.x, 172.16-31.x, 192.168.x)
function esLocal(enlace as String) as Boolean
    if LCase(Left(enlace, 7)) <> "http://" then return false
    resto = Mid(enlace, 8)
    for each marca in ["/", "?", "#"]
        corte = Instr(1, resto, marca)
        if corte > 0 then resto = Left(resto, corte - 1)
    end for
    if Instr(1, resto, "@") > 0 then return false
    if Instr(1, resto, "\") > 0 then return false
    corte = Instr(1, resto, ":")
    if corte > 0 then resto = Left(resto, corte - 1)
    n = resto.Split(".")
    if n.Count() <> 4 then return false
    patron = CreateObject("roRegex", "^[0-9]{1,3}$", "")
    for each trozo in n
        if not patron.IsMatch(trozo) then return false
        if Val(trozo, 10) > 255 then return false
    end for
    a = Val(n[0], 10)
    b = Val(n[1], 10)
    if a = 10 then return true
    if a = 192 and b = 168 then return true
    if a = 172 and b >= 16 and b <= 31 then return true
    return false
end function

sub quitaNota()
    m.top.findNode("notaFondo").visible = false
end sub

' Detiene todo sin cambiar el texto de la pantalla
sub limpiar()
    m.limite.control = "stop"
    m.modo = ""
    m.video.control = "stop"
    m.audio.control = "stop"
    m.video.visible = false
    m.foto.visible = false
    m.foto.uri = ""
    m.caratula.visible = false
    m.caratula.uri = ""
    m.fondo.visible = true
    m.titulo.visible = true
    m.estado.visible = true
    m.top.setFocus(true)
end sub

sub espera(aviso as String)
    limpiar()
    m.titulo.text = "CASTV"
    if aviso = ""
        m.estado.text = "Listo. Envía algo desde tu teléfono."
    else
        m.estado.text = aviso
    end if
end sub

sub alEstadoVideo()
    if m.modo <> "video" then return
    s = m.video.state
    if s = "playing"
        m.limite.control = "stop"
        m.titulo.visible = false
        m.estado.visible = false
        m.fondo.visible = false
    else if s = "error"
        print "CASTV error video "; m.video.errorCode; " "; m.video.errorMsg
        espera("No pude reproducir este formato o el teléfono dejó de responder.")
    else if s = "finished"
        espera("")
    end if
end sub

sub alEstadoAudio()
    if m.modo <> "audio" then return
    s = m.audio.state
    if s = "playing"
        m.limite.control = "stop"
        m.estado.text = "Sonando"
    else if s = "paused"
        m.estado.text = "En pausa"
    else if s = "error"
        print "CASTV error audio "; m.audio.errorCode; " "; m.audio.errorMsg
        espera("No pude reproducir este audio.")
    else if s = "finished"
        espera("")
    end if
end sub

sub alEstadoFoto()
    if m.modo <> "foto" then return
    s = m.foto.loadStatus
    if s = "ready"
        m.limite.control = "stop"
        m.foto.visible = true
        m.titulo.visible = false
        m.estado.visible = false
    else if s = "failed"
        espera("No pude abrir esta foto.")
    end if
end sub

sub alLimite()
    espera("No llegó el contenido en 30 segundos. Revisa que el teléfono esté en el mismo Wi-Fi.")
end sub

function onKeyEvent(key as String, press as Boolean) as Boolean
    if not press then return false
    if key = "back"
        if m.modo = "" then return false
        espera("")
        return true
    end if
    if m.modo = "audio"
        if key = "play" or key = "OK"
            if m.audio.state = "playing"
                m.audio.control = "pause"
            else if m.audio.state = "paused"
                m.audio.control = "resume"
            end if
            return true
        end if
    end if
    return false
end function
