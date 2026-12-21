package selfhostedchecks.checks

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigInteger

private val requiredRootFields = setOf(
    "version",
    "software",
    "protocols",
    "services",
    "openRegistrations",
    "usage",
    "metadata",
)
private val rootFields = requiredRootFields
private val softwareFields = setOf("name", "version")
private val serviceFields = setOf("inbound", "outbound")
private val usageFields = setOf("users", "localPosts", "localComments")
private val userCounters = setOf("total", "activeHalfyear", "activeMonth")
private val localCounters = setOf("localPosts", "localComments")
private val softwareNamePattern = Regex("^[a-z0-9-]+$")
private val allowedProtocols = setOf(
    "activitypub",
    "buddycloud",
    "dfrn",
    "diaspora",
    "libertree",
    "ostatus",
    "pumpio",
    "tent",
    "xmpp",
    "zot",
)
private val allowedInboundServices = setOf(
    "atom1.0",
    "gnusocial",
    "imap",
    "pnut",
    "pop3",
    "pumpio",
    "rss2.0",
    "twitter",
)
private val allowedOutboundServices = setOf(
    "atom1.0",
    "blogger",
    "buddycloud",
    "diaspora",
    "dreamwidth",
    "drupal",
    "facebook",
    "friendica",
    "gnusocial",
    "google",
    "insanejournal",
    "libertree",
    "linkedin",
    "livejournal",
    "mediagoblin",
    "myspace",
    "pinterest",
    "pnut",
    "posterous",
    "pumpio",
    "redmatrix",
    "rss2.0",
    "smtp",
    "tent",
    "tumblr",
    "twitter",
    "wordpress",
    "xmpp",
)

internal fun validateNodeInfo20(document: JsonObject): String? {
    if (!document.keys.containsAll(requiredRootFields) || !rootFields.containsAll(document.keys)) {
        return "nodeinfo root fields must include ${requiredRootFields.joinToString()} and contain no unsupported fields"
    }
    if (document.requiredString("version") != "2.0") {
        return "nodeinfo version must be '2.0'"
    }

    val software = document["software"] as? JsonObject
        ?: return "nodeinfo software must be an object"
    if (software.keys != softwareFields) {
        return "nodeinfo software must contain only name and version"
    }
    val softwareName = software.requiredString("name")
    if (softwareName == null || !softwareNamePattern.matches(softwareName)) {
        return "nodeinfo software.name is missing or invalid"
    }
    if (software.requiredString("version") == null) {
        return "nodeinfo software.version must be a non-empty string"
    }

    val protocols = document.stringEnumArray("protocols", allowedProtocols)
    if (protocols.isNullOrEmpty()) {
        return "nodeinfo protocols must contain at least one supported protocol"
    }

    val services = document["services"] as? JsonObject
        ?: return "nodeinfo services must be an object"
    if (services.keys != serviceFields) {
        return "nodeinfo services must contain only inbound and outbound"
    }
    if (services.stringEnumArray("inbound", allowedInboundServices) == null) {
        return "nodeinfo services.inbound contains invalid values"
    }
    if (services.stringEnumArray("outbound", allowedOutboundServices) == null) {
        return "nodeinfo services.outbound contains invalid values"
    }

    if (document.booleanField("openRegistrations") == null) {
        return "nodeinfo openRegistrations must be a boolean"
    }

    val usage = document["usage"] as? JsonObject
        ?: return "nodeinfo usage must be an object"
    if (usage.keys.any { it !in usageFields }) {
        return "nodeinfo usage contains unsupported fields"
    }
    val users = usage["users"] as? JsonObject
        ?: return "nodeinfo usage.users must be an object"
    if (users.keys.any { it !in userCounters }) {
        return "nodeinfo usage.users contains unsupported fields"
    }
    for (counter in userCounters) {
        if (counter in users && users.nonNegativeIntField(counter) == null) {
            return "nodeinfo usage.users.$counter must be a non-negative integer"
        }
    }
    for (counter in localCounters) {
        if (counter in usage && usage.nonNegativeIntField(counter) == null) {
            return "nodeinfo usage.$counter must be a non-negative integer"
        }
    }

    if (document["metadata"] !is JsonObject) {
        return "nodeinfo metadata must be an object"
    }
    return null
}

private fun JsonObject.stringEnumArray(name: String, allowed: Set<String>): List<String>? {
    val array = this[name] as? JsonArray ?: return null
    val values = mutableListOf<String>()
    for (element in array) {
        val value = (element as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.takeIf { it in allowed }
            ?: return null
        values += value
    }
    return values
}

private fun JsonObject.booleanField(name: String): Boolean? =
    (this[name] as? JsonPrimitive)
        ?.takeIf { !it.isString }
        ?.content
        ?.toBooleanStrictOrNull()

private fun JsonObject.nonNegativeIntField(name: String): BigInteger? =
    (this[name] as? JsonPrimitive)
        ?.takeIf { !it.isString }
        ?.content
        ?.toBigIntegerOrNull()
        ?.takeIf { it >= BigInteger.ZERO }
