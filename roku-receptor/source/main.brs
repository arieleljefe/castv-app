' CASTV receptor para Roku (ROKU-RECEPTOR-1)
' Recibe ordenes por /launch/dev (al abrir) y por /input (ya abierto).
sub Main(args as Dynamic)
    screen = CreateObject("roSGScreen")
    port = CreateObject("roMessagePort")
    screen.setMessagePort(port)
    entrada = CreateObject("roInput")
    entrada.setMessagePort(port)

    scene = screen.CreateScene("CastvScene")
    screen.show()
    scene.signalBeacon("AppLaunchComplete")
    if args <> invalid then scene.orden = args

    while true
        msg = wait(0, port)
        if type(msg) = "roSGScreenEvent"
            if msg.isScreenClosed() then return
        else if type(msg) = "roInputEvent"
            if msg.isInput() then scene.orden = msg.getInfo()
        end if
    end while
end sub
