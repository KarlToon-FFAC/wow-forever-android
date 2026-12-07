package app.gamenative.ui.screen.wow.auth

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONObject

/** Edit only Client.HardwareAcceleration, preserve all other text including sign-in state. */
internal object OfficialBnetHardwarePreference {
    private val key = Regex("(\"HardwareAcceleration\"\\s*:\\s*)\"(?:true|false)\"", RegexOption.IGNORE_CASE)
    private val client = Regex("\"Client\"\\s*:\\s*\\{")

    fun apply(file: File, enabled: Boolean) {
        val original = file.readText(Charsets.UTF_8)
        val body = original.removePrefix("\uFEFF")
        val before = JSONObject(body)
        val oldClient = before.getJSONObject("Client")
        val value = enabled.toString()
        if (oldClient.optString("HardwareAcceleration") == value) return
        val existing = key.findAll(body).toList()
        val updated = if (oldClient.has("HardwareAcceleration")) {
            check(existing.size == 1) { "Ambiguous Battle.net hardware setting" }
            val match = existing.single()
            body.replaceRange(match.range, match.groupValues[1] + "\"" + value + "\"")
        } else {
            check(existing.isEmpty())
            val start = checkNotNull(client.find(body)).range.last + 1
            val comma = if (oldClient.length() > 0) "," else ""
            body.substring(0, start) + "\n    \"HardwareAcceleration\": \"$value\"$comma" + body.substring(start)
        }
        val after = JSONObject(updated)
        check(after.getJSONObject("Client").getString("HardwareAcceleration") == value)
        val expected = JSONObject(body)
        expected.getJSONObject("Client").put("HardwareAcceleration", value)
        check(normalized(expected) == normalized(after)) { "Unexpected Battle.net config change" }
        val tmp = Files.createTempFile(file.parentFile!!.toPath(), ".bnet-gpu-", ".tmp").toFile()
        try {
            tmp.writeText((if (original.startsWith("\uFEFF")) "\uFEFF" else "") + updated, Charsets.UTF_8)
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally { tmp.delete() }
    }

    private fun normalized(obj: JSONObject): Map<String, Any?> =
        obj.keys().asSequence().associateWith { k ->
            val v = obj.get(k)
            if (v is JSONObject) normalized(v) else v.toString()
        }
}
