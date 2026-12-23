package com.castv.app

/** [BUSCA-46] Traduce lo que se escribe en español a las etiquetas (en inglés) del reconocedor de fotos. */
object BuscaFotosLogica {

    /** [caras] = caras que se ven; [etiquetas] en minúsculas. */
    data class Foto(val caras: Int, val etiquetas: Set<String>)

    private val temas = mapOf(
        "playa" to "beach", "montana" to "mountain cliff", "nieve" to "snow snowboarding sled sledding glacier",
        "lago" to "lake", "rio" to "river waterfall", "cascada" to "waterfall", "bosque" to "forest jungle",
        "arbol" to "tree", "flor" to "flower petal", "planta" to "plant flora", "jardin" to "garden",
        "parque" to "park playground", "cielo" to "sky", "atardecer" to "sunset", "desierto" to "desert dune",
        "piscina" to "pool swimming", "barco" to "boat sailboat speedboat", "puente" to "bridge",
        "edificio" to "building skyline tower", "iglesia" to "church", "carretera" to "road",
        "perro" to "dog", "gato" to "cat", "mascota" to "pet dog cat", "pajaro" to "bird", "caballo" to "horse",
        "coche" to "car vehicle", "carro" to "car vehicle", "auto" to "car vehicle", "moto" to "motorcycle",
        "bicicleta" to "bicycle cycling", "avion" to "airplane aircraft", "tren" to "train", "autobus" to "bus",
        "comida" to "food cuisine fast food supper", "torta" to "cake", "pastel" to "cake",
        "pizza" to "pizza", "fruta" to "fruit", "cafe" to "coffee",
        "cumpleanos" to "cake party balloon", "fiesta" to "party balloon nightclub", "globo" to "balloon",
        "boda" to "wedding marriage", "graduacion" to "graduation mortarboard", "navidad" to "christmas santa claus",
        "concierto" to "concert", "baile" to "dance ballroom", "bebe" to "baby", "sonrisa" to "smile laugh",
        "deporte" to "sports soccer stadium", "futbol" to "soccer", "moneda" to "money", "dinero" to "money",
        "recibo" to "receipt", "captura" to "screenshot", "computadora" to "computer",
        "telefono" to "mobile phone", "selfie" to "selfie", "noche" to "moon star neon")

    private val vacias = setOf("de", "del", "la", "el", "las", "los", "en", "con", "un", "una", "y", "mi", "mis", "foto", "fotos")
    private val caras = setOf("cara", "caras", "persona", "personas", "gente")
    private val grupo = setOf("grupo", "grupos")

    private fun singular(p: String): String = when {
        p in temas || p in caras || p in grupo -> p
        p.endsWith("es") && p.dropLast(2) in temas -> p.dropLast(2)
        p.endsWith("s") && p.dropLast(1) in temas -> p.dropLast(1)
        else -> p
    }

    private fun palabras(consulta: String): List<String> =
        BuscaDicho.normalizar(consulta).split(' ').filter { it.isNotEmpty() && it !in vacias }.map { singular(it) }

    fun desconocidas(consulta: String): List<String> =
        palabras(consulta).filter { it !in temas && it !in caras && it !in grupo }

    /** Con varias palabras, la foto debe cumplirlas todas. Una palabra desconocida no encuentra nada. */
    fun coincide(f: Foto, consulta: String): Boolean {
        val ps = palabras(consulta)
        return ps.isNotEmpty() && ps.all { p ->
            when (p) {
                in caras -> f.caras > 0
                in grupo -> f.caras >= 3
                else -> temas[p]?.let { t -> f.etiquetas.any { e -> " $e " in " $t " } } == true
            }
        }
    }
}
