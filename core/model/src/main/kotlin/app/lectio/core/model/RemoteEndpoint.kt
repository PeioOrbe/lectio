package app.lectio.core.model

/**
 * La dirección del servidor del modelo del PC (fase 9, docs/10 §145–§147) y **la política de red de la
 * app**, en Kotlin puro. Es la única barrera entre la app y un HTTP sin cifrar hacia Internet: el
 * manifiesto de `:qgen:remote` permite el texto en claro en toda la app, porque un
 * `network_security_config` no sabe expresar rangos de direcciones (CLAUDE.md, regla 7). Así que la
 * regla vive aquí, una sola vez, y la usan todos los que tocan la dirección: `coherent()` para guardarla
 * normalizada, Ajustes para decir por qué no se usa, `RemoteModelAccess` antes de cada pasada de la cola
 * y el transporte antes de abrir cada conexión.
 *
 * La regla: con `https`, cualquier host; con `http`, solo la red local ([isLocal]). El servicio de la fuerza
 * del PC (fase 12) pide más, `http` **y** red local ([isLanHttp]), y lo mira igual antes de cada petición y de
 * cada conexión (G802).
 *
 * Se obtiene de [parse], que normaliza: esquema y host en minúsculas, el host IPv6 sin corchetes y el
 * puerto siempre explícito. Así [authority] es la forma única de una dirección, la que se guarda como
 * «host aceptado» en el aviso de §147 y la que se compara después: dos maneras de escribir el mismo
 * servidor dan la misma cadena, y dos servidores distintos nunca. Una construida a mano no pasa por esa
 * normalización, pero [isAllowed] sigue mirando su host tal cual: lo que no se reconoce como local no se
 * admite en claro.
 */
data class RemoteEndpoint(
    /** [HTTP] o [HTTPS]. */
    val scheme: String,
    /** En minúsculas y, si es IPv6, sin corchetes (`::1`). */
    val host: String,
    val port: Int,
) {
    /** `host:puerto`, con corchetes si el host es IPv6: `192.168.1.20:11434`, `[::1]:11434`. */
    val authority: String
        get() = if (IPV6_SEPARATOR in host) "[$host]:$port" else "$host:$port"

    /** Esquema y [authority], sin ruta: `http://192.168.1.20:11434`. [parse] la vuelve a dar igual. */
    val baseUrl: String
        get() = "$scheme$SCHEME_SEPARATOR$authority"

    /** Si el host es de la red local por su forma, sin resolver ningún nombre ([isLocalHost]). */
    val isLocal: Boolean
        get() = isLocalHost(host)

    /** Si se puede abrir una conexión: cifrada a cualquier sitio, o en claro dentro de la red local. */
    val isAllowed: Boolean
        get() = scheme == HTTPS || isLocal

    /**
     * Si vale para el servicio de la fuerza del PC (fase 12, G802): **en claro y en la red local**, las dos
     * cosas. Es más estricto que [isAllowed], que admite `https` a cualquier host, y a propósito: ese servicio
     * solo habla `http` y solo existe en casa, así que una `https`, aunque sea a un host local, no es la suya, y
     * una `http` de fuera no se abre nunca. Como [isLocal], mira la forma del host y no resuelve ningún nombre.
     */
    val isLanHttp: Boolean
        get() = scheme == HTTP && isLocal

    companion object {
        const val HTTP = "http"
        const val HTTPS = "https"

        /** El puerto en que escucha Ollama si no se le dice otro. */
        const val OLLAMA_PORT = 11434

        const val HTTPS_PORT = 443

        /**
         * La dirección que escribió el lector, entendida, o `null` si no se entiende.
         *
         * - Se recortan los espacios de los extremos; sin `://` se entiende `http://`, que es como se
         *   nombra un Ollama en casa (`192.168.1.20`).
         * - El esquema es `http` o `https`, sin distinguir mayúsculas; cualquier otro da `null`.
         * - Sin puerto, [defaultPort] en `http` —de fábrica [OLLAMA_PORT], que es lo que piden todas las
         *   llamadas de la fase 9; la fuerza pasa el suyo, `StrengthDefinitions.PC_PORT`— y [HTTPS_PORT] en
         *   `https`; con él, de 1 a 65535. Un [defaultPort] fuera de ese rango es un error de quien llama, no
         *   del texto, y lanza `IllegalArgumentException`.
         * - Admite una `/` final y nada más: una ruta, una consulta, un fragmento o unas credenciales dan
         *   `null`. El cliente pide sus rutas (`/api/chat`) sobre [baseUrl], y una ruta aquí se perdería
         *   sin avisar; unas credenciales, además, acabarían guardadas en claro en los ajustes.
         * - El host es un nombre ASCII de etiquetas no vacías (letras, cifras y guiones) o un IPv6 entre
         *   corchetes. Un IPv6 sin corchetes no se entiende: sus `:` se confunden con el del puerto.
         *
         * No mira si la dirección se **admite**: una `http` a una IP pública se entiende y sale con
         * [isAllowed] a `false`, para que Ajustes pueda decir por qué no se usa en vez de «no se
         * entiende».
         */
        fun parse(
            text: String,
            defaultPort: Int = OLLAMA_PORT,
        ): RemoteEndpoint? {
            require(defaultPort in PORTS) { "un puerto por defecto va de 1 a 65535, no $defaultPort" }
            val trimmed = text.trim()
            val full = if (SCHEME_SEPARATOR in trimmed) trimmed else "$HTTP$SCHEME_SEPARATOR$trimmed"
            val scheme = full.substringBefore(SCHEME_SEPARATOR).lowercase()
            val rest = full.substringAfter(SCHEME_SEPARATOR)
            val authority = rest.substringBefore(PATH_SEPARATOR)
            val path = rest.substring(authority.length)
            val understood = scheme in SCHEMES && path in ACCEPTED_PATHS && rest.none { it in FORBIDDEN }
            return if (understood) endpointOf(scheme, authority, defaultPort) else null
        }

        /**
         * Si [host] es de la red local **por su forma**: un literal IPv4 de 10/8, 172.16/12 (de 172.16 a
         * 172.31), 192.168/16 o 127/8, escrito con cuatro octetos de 0 a 255 y sin ceros a la izquierda;
         * `::1`; `localhost`; `10.0.2.2`, que es el PC visto desde el emulador; y los nombres `*.local`
         * de mDNS. Nada más: ni 169.254/16, ni fc00::/7, ni otras formas de escribir un IPv4 (`010.0.0.1`
         * se lee en octal en algunas bibliotecas y en decimal en otras, así que no se da por privado).
         *
         * **No se resuelve ningún nombre**, y es deliberado. Resolver para comprobar y resolver para
         * conectar son dos consultas al DNS, y quien controle la respuesta puede contestar una dirección
         * privada a la primera y una pública a la segunda (*DNS rebinding*): la comprobación pasaría y la
         * conexión saldría en claro a Internet. Un literal no se puede redirigir, y `localhost` y `.local`
         * son locales por definición. Por eso `10.0.0.1.nip.io`, que un DNS público resuelve a 10.0.0.1,
         * **no** es local aquí. Y además resolver pide red, que `coherent()` y esta clase no tienen.
         *
         * Queda un riesgo aceptado: un nombre `.local` lo contesta por mDNS cualquiera de la red, y puede
         * contestar una IP pública.
         */
        fun isLocalHost(host: String): Boolean {
            val name = host.lowercase()
            val privateIpv4 = ipv4Of(name)?.let { octets -> PRIVATE_IPV4.any { it.contains(octets) } } == true
            return name in LOCAL_NAMES || isMdnsName(name) || privateIpv4
        }
    }
}

/** El resto de [RemoteEndpoint.parse], con el esquema ya comprobado y sin ruta. */
private fun endpointOf(
    scheme: String,
    authority: String,
    defaultHttpPort: Int,
): RemoteEndpoint? {
    val split = splitAuthority(authority.lowercase())
    val defaultPort = if (scheme == RemoteEndpoint.HTTPS) RemoteEndpoint.HTTPS_PORT else defaultHttpPort
    val port = when {
        split == null -> null
        split.port == null -> defaultPort
        else -> portOf(split.port)
    }
    return if (split != null && port != null) RemoteEndpoint(scheme, split.host, port) else null
}

/** Separa host y puerto, o `null` si el host no tiene una forma válida. */
private fun splitAuthority(authority: String): HostPort? = if (authority.startsWith('[')) {
    val close = authority.indexOf(']')
    val host = if (close > 0) authority.substring(1, close) else ""
    val after = if (close > 0) authority.substring(close + 1) else ""
    when {
        !isIpv6Literal(host) -> null
        after.isEmpty() -> HostPort(host, null)
        after.startsWith(PORT_SEPARATOR) -> HostPort(host, after.drop(1))
        else -> null
    }
} else {
    val host = authority.substringBefore(PORT_SEPARATOR)
    val port = if (PORT_SEPARATOR in authority) authority.substringAfter(PORT_SEPARATOR) else null
    HostPort(host, port).takeIf { isHostName(host) && port?.contains(PORT_SEPARATOR) != true }
}

private fun portOf(text: String): Int? = text
    .takeIf { it.length in 1..MAX_PORT_DIGITS && it.all(::isAsciiDigit) }
    ?.toInt()
    ?.takeIf { it in PORTS }

/** Etiquetas no vacías de letras ASCII, cifras y guiones; sin punto final. `""` es una etiqueta vacía. */
private fun isHostName(host: String): Boolean =
    host.split('.').all { label -> label.isNotEmpty() && label.all { it in HOST_CHARS } }

/**
 * Un IPv6 entre corchetes, por sus caracteres y con dos `:` al menos, que tiene hasta el más corto
 * (`::`). No se valida la gramática entera: basta con que no se cuele nada que no sea una dirección —ni
 * un `%` de zona, ni un nombre—, porque la única que cuenta como local es `::1` literal, y cualquier
 * otra, bien o mal escrita, no se admite en claro.
 */
private fun isIpv6Literal(host: String): Boolean =
    host.count { it == IPV6_SEPARATOR } >= MIN_IPV6_SEPARATORS && host.all { it in IPV6_CHARS }

private fun isMdnsName(name: String): Boolean {
    val prefix = name.removeSuffix(MDNS_SUFFIX)
    return prefix != name && prefix.isNotEmpty() && !prefix.endsWith('.')
}

/** Los cuatro octetos de un literal IPv4 estricto, o `null` si [name] no lo es. */
private fun ipv4Of(name: String): List<Int>? = name.split('.')
    .takeIf { parts -> parts.size == IPV4_OCTETS && parts.all(::isOctet) }
    ?.map(String::toInt)

private fun isOctet(part: String): Boolean {
    val digits = part.length in 1..MAX_OCTET_DIGITS && part.all(::isAsciiDigit)
    return digits && (part == "0" || !part.startsWith('0')) && part.toInt() <= MAX_OCTET
}

/** Solo `0`–`9`: `Char.isDigit` admite también las cifras de otras escrituras. */
private fun isAsciiDigit(c: Char): Boolean = c in '0'..'9'

/** El host y el puerto tal como vienen escritos; `port` es `null` si no se escribió. */
private data class HostPort(
    val host: String,
    val port: String?,
)

/** Un bloque privado de IPv4 por sus dos primeros octetos, que es todo lo que hace falta para estos. */
private class Ipv4Block(
    val first: Int,
    val second: IntRange,
) {
    fun contains(octets: List<Int>): Boolean = octets[0] == first && octets[1] in second
}

private val PRIVATE_IPV4 = listOf(
    Ipv4Block(first = 10, second = 0..255),
    Ipv4Block(first = 172, second = 16..31),
    Ipv4Block(first = 192, second = 168..168),
    Ipv4Block(first = 127, second = 0..255),
)

/** `10.0.2.2` ya cae en 10/8; va con nombre propio porque es la dirección del PC desde el emulador. */
private val LOCAL_NAMES = setOf("localhost", "::1", "10.0.2.2")

private val SCHEMES = setOf(RemoteEndpoint.HTTP, RemoteEndpoint.HTTPS)
private val ACCEPTED_PATHS = setOf("", "/")

/** Consulta, fragmento, credenciales y la barra invertida, que algunos clientes leen como `/`. */
private const val FORBIDDEN = "?#@\\"

private const val SCHEME_SEPARATOR = "://"
private const val PATH_SEPARATOR = '/'
private const val PORT_SEPARATOR = ':'
private const val IPV6_SEPARATOR = ':'
private const val MDNS_SUFFIX = ".local"
private const val HOST_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789-"
private const val IPV6_CHARS = "0123456789abcdef:."
private const val MIN_IPV6_SEPARATORS = 2
private const val IPV4_OCTETS = 4
private const val MAX_OCTET = 255
private const val MAX_OCTET_DIGITS = 3
private const val MAX_PORT_DIGITS = 5
private val PORTS = 1..65_535
