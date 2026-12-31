package org.openmbee.flexo.sysmlv2

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.config.*
import io.ktor.server.plugins.autohead.*
import io.ktor.server.plugins.calllogging.*
import io.ktor.server.plugins.compression.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.plugins.defaultheaders.*
import io.ktor.server.plugins.cors.routing.*
import io.ktor.server.response.*
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.resources.*
import io.ktor.server.routing.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import io.ktor.server.application.ApplicationStopped
import org.openmbee.flexo.sysmlv2.apis.*
import org.openmbee.opensysml.OpenSysMLException
import org.openmbee.flexo.sysmlv2.models.Error

lateinit var GlobalFlexoConfig: FlexoConfig
/** Textual-notation converter; null when flexo.opensysml.url is empty (feature off). */
var OpenSysmlNotationService: OpenSysmlNotation? = null
lateinit var FlexoHttpClient: HttpClient
fun main(args: Array<String>): Unit = io.ktor.server.netty.EngineMain.main(args)

@Suppress("unused")
fun Application.module() {
    GlobalFlexoConfig = flexoConfig
    OpenSysmlNotationService = GlobalFlexoConfig.opensysmlUrl.takeIf { it.isNotBlank() }?.let { OpenSysmlNotation(it) }
    check(GlobalFlexoConfig.opensysmlValidate == ValidationLevel.OFF || OpenSysmlNotationService != null) {
        "flexo.opensysml.validate=${GlobalFlexoConfig.opensysmlValidate.name.lowercase()} (FLEXO_OPENSYSML_VALIDATE) " +
            "needs flexo.opensysml.url (FLEXO_OPENSYSML_URL) to point at a sysml-grpc service"
    }
    FlexoHttpClient = HttpClient() {
        install(HttpTimeout) {
            requestTimeoutMillis = GlobalFlexoConfig.defaultTimeout * 1000
        }
    }
    environment.monitor.subscribe(ApplicationStopped) {
        OpenSysmlNotationService?.close()
        OpenSysmlNotationService = null
        FlexoHttpClient.close()
    }
    install(DefaultHeaders)
    install(CallLogging)
    /*install(DropwizardMetrics) {
        val reporter = Slf4jReporter.forRegistry(registry)
            .outputTo(this@main.log)
            .convertRatesTo(TimeUnit.SECONDS)
            .convertDurationsTo(TimeUnit.MILLISECONDS)
            .build()
        reporter.start(10, TimeUnit.SECONDS)
    }*/
    install(ContentNegotiation) {
        json(ApiJson)
        /*gson {
            registerTypeAdapter(OffsetDateTime::class.java, OffsetDateTimeAdapter)
            registerTypeAdapter(LocalDateTime::class.java, LocalDateTimeAdapter)
        }*/
        //register(ContentType.Application.Json, GsonConverter())
    }
    // cross-origin access is opt-in: without configured origins no CORS
    // headers are sent, so a page on another site cannot read responses to
    // requests it attaches an Authorization header to
    if (GlobalFlexoConfig.corsAllowedOrigins.isNotEmpty()) install(CORS) {
        allowCredentials = true

        allowHeader(HttpHeaders.Authorization)
        allowHeader(HttpHeaders.ContentType)
        allowHeader(HttpHeaders.ETag)
        allowHeader(HttpHeaders.IfMatch)
        allowHeader(HttpHeaders.IfNoneMatch)
        allowHeader(HttpHeaders.SLUG)

        allowMethod(HttpMethod.Head)
        allowMethod(HttpMethod.Get)
        allowMethod(HttpMethod.Post)
        allowMethod(HttpMethod.Put)
        allowMethod(HttpMethod.Patch)
        allowMethod(HttpMethod.Delete)

        exposeHeader("Accept-Post")
        exposeHeader("Accept-Patch")
        exposeHeader("Accept-Put")
        exposeHeader(HttpHeaders.Allow)
        exposeHeader(HttpHeaders.ETag)
        exposeHeader("Flexo-Branch-Precondition")
        exposeHeader(HttpHeaders.Date)
        exposeHeader(HttpHeaders.Location)
        exposeHeader(HttpHeaders.Link)
        exposeHeader("Flexo-Mms-Layer-1")
        exposeHeader(DIAGNOSTIC_HEADER)

        GlobalFlexoConfig.corsAllowedOrigins.forEach { origin ->
            val scheme = origin.substringBefore("://", "")
            val host = origin.substringAfter("://")
            if (scheme.isEmpty()) allowHost(host, listOf("http", "https"))
            else allowHost(host, listOf(scheme))
        }
    }
    install(AutoHeadResponse) // see https://ktor.io/docs/autoheadresponse.html
    install(Compression, ApplicationCompressionConfiguration()) // see https://ktor.io/docs/compression.html
    //install(HSTS, ApplicationHstsConfiguration()) // see https://ktor.io/docs/hsts.html
    install(Resources)
    install(StatusPages) {
        // failures respond with the spec's Error shape so clients can
        // parse them uniformly
        // notation requests carry a non-JSON Accept/Content-Type; answer in the
        // spec Error shape regardless of what the client said it accepts
        exception<NotationUnavailableError> { call, cause ->
            call.respondJsonError(cause.status, cause.message ?: cause.status.description)
        }
        exception<NotationConversionError> { call, cause ->
            call.respondJsonError(HttpStatusCode.BadRequest, cause.message ?: "Bad Request")
        }
        exception<ModelValidationError> { call, cause ->
            call.reportDiagnostics("validation", cause.diagnostics)
            call.respondJsonError(HttpStatusCode.UnprocessableEntity, cause.message ?: "Unprocessable Entity")
        }
        exception<OpenSysMLException> { call, cause ->
            // the address and the client's message stay in the log; the response
            // only says the upstream service failed
            call.application.log.error("OpenSysML service at ${OpenSysmlNotationService?.address} failed", cause)
            call.respondJsonError(HttpStatusCode.BadGateway, "OpenSysML service unavailable")
        }
        exception<InvalidSysmlSerializationError> { call, cause ->
            call.respond(HttpStatusCode.BadRequest,
                Error(Error.AtType.Error, cause.message ?: "Bad Request"))
        }
        exception<BadRequestException> { call, cause ->
            call.respond(HttpStatusCode.BadRequest,
                Error(Error.AtType.Error, cause.message ?: "Bad Request"))
        }
        exception<NotImplementedError> { call, cause ->
            call.respond(HttpStatusCode.NotImplemented,
                Error(Error.AtType.Error, cause.message ?: "Not Implemented"))
        }
        exception<Throwable> { call, cause ->
            // do not leak internal details (exception messages may contain
            // IRIs, paths, or upstream internals)
            call.application.log.error("unhandled exception", cause)
            call.respond(HttpStatusCode.InternalServerError,
                Error(Error.AtType.Error, "Internal Server Error"))
        }
    }
    routing {
        route(GlobalFlexoConfig.basePath) {
            BranchApi()
            CommitApi()
            DiffMergeApi()
            ElementApi()
            MetaApi()
            ProjectApi()
            QueryApi()
            RelationshipApi()
            TagApi()
        }
    }
}


/**
 * Accesses the environment config property (or null) at the given config key
 */
fun Application.property(key: String): ApplicationConfigValue? {
    return environment.config.propertyOrNull(key)
}

/**
 * Flexo config struct
 */
/** The API's JSON configuration, shared by content negotiation and the explicit JSON responses. */
val ApiJson = Json {
    isLenient = true
    prettyPrint = true
    ignoreUnknownKeys = true
    classDiscriminator = "@type"
}

/** Respond with JSON regardless of the request's Accept header (notation clients accept text/plain). */
suspend inline fun <reified T> ApplicationCall.respondJson(value: T, status: HttpStatusCode = HttpStatusCode.OK) =
    respondText(ApiJson.encodeToString(value), ContentType.Application.Json, status)

internal suspend fun ApplicationCall.respondJsonError(status: HttpStatusCode, description: String) =
    respondJson(Error(Error.AtType.Error, description), status)

data class FlexoConfig(
    val protocol: URLProtocol,
    val host: String,
    val port: Int,
    val org: String,
    val defaultTimeout: Long,
    val auth: String,
    val basePath: String,
    // origins allowed for CORS ("scheme://host[:port]", space-separated);
    // empty disables cross-origin access altogether
    val corsAllowedOrigins: List<String> = emptyList(),
    val opensysmlUrl: String = "",
    val opensysmlValidate: ValidationLevel = ValidationLevel.OFF,
    val conditionalCommits: Boolean = false
)

/**
 * Gets the Flexo config object from environment config
 */
val Application.flexoConfig: FlexoConfig
    get() {
        val protocol = URLProtocol.createOrDefault( property("flexo.protocol")?.getString() ?: "http")
        val host = property("flexo.host")?.getString() ?: "localhost"
        val port = property("flexo.port")?.getString()?.toInt() ?: 8080
        val org = property("flexo.org")?.getString() ?: "sysmlv2"
        val defaultTimeout = property("flexo.defaultTimeout")?.getString()?.toLong() ?: 60L
        val auth = property("flexo.auth")?.getString() ?: ""
        val basePath = property("flexo.basePath")?.getString() ?: ""
        val corsAllowedOrigins = property("flexo.corsAllowedOrigins")?.getString()
            ?.split(" ")?.filter { it.isNotBlank() } ?: emptyList()
        val opensysmlUrl = property("flexo.opensysml.url")?.getString() ?: ""
        val opensysmlValidate = property("flexo.opensysml.validate")?.getString()?.takeIf { it.isNotBlank() }?.let {
            ValidationLevel.parseOrNull(it) ?: throw IllegalArgumentException(
                "flexo.opensysml.validate (FLEXO_OPENSYSML_VALIDATE) must be one of ${ValidationLevel.names}, got '$it'")
        } ?: ValidationLevel.OFF
        val conditionalCommits = property("flexo.conditionalCommits")?.getString()?.toBooleanStrictOrNull() ?: false
        return FlexoConfig(protocol, host, port, org, defaultTimeout, auth, basePath, corsAllowedOrigins, opensysmlUrl, opensysmlValidate, conditionalCommits)
    }
