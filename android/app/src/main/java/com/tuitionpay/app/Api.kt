package com.tuitionpay.app

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.IOException

/** Network failure (no connection / timeout). UI shows a friendly message. */
class ApiNetworkException : Exception("network")
/** Server failure (HTTP error / bad response). UI shows a friendly message. */
class ApiServerException(val code: Int = 0) : Exception("server")

/** Map any failure to a friendly EN/GU message. Raw exception text NEVER reaches UI. */
fun friendlyApiError(vm: AppVm, e: Throwable): String = when {
    e is ApiNetworkException || e is IOException || !vm.online -> vm.s.networkError
    else -> vm.s.serverErrorFriendly
}

/** Server API client (contract: ~/workspace/shree-hari-tuition-app/CONTRACT.md).
 *  Used only when a server URL is set in Settings; local/demo mode is the fallback. */
object Api {
    private fun call(base: String, method: String, path: String, token: String, body: JSONObject?,
                     connectMs: Int = 10000, readMs: Int = 15000): JSONObject {
      try {
        val conn = URL(base.trimEnd('/') + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = connectMs; conn.readTimeout = readMs
        if (token.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.readText() ?: "{}"
        val json = try { JSONObject(text) } catch (e: Exception) { JSONObject() }
        if (code !in 200..299) throw ApiServerException(code)
        return json
      } catch (e: ApiServerException) { throw e
      } catch (e: IOException) { throw ApiNetworkException()
      } catch (e: Exception) { throw ApiServerException() }
    }

    fun login(base: String, identifier: String, password: String): JSONObject =
        call(base, "POST", "/api/auth/login", "", JSONObject()
            .put("identifier", identifier).put("password", password))

    fun signup(base: String, name: String, email: String, phone: String, password: String): JSONObject =
        call(base, "POST", "/api/auth/signup", "", JSONObject()
            .put("name", name).put("email", email).put("phone", phone).put("password", password))

    fun forgot(base: String, email: String): JSONObject =
        call(base, "POST", "/api/auth/forgot", "", JSONObject().put("email", email))

    fun dashboard(base: String, token: String, year: String): JSONObject =
        call(base, "GET", "/api/dashboard?year=$year", token, null)

    fun students(base: String, token: String, year: String): JSONObject =
        call(base, "GET", "/api/students?year=$year&status=all", token, null)

    fun createStudent(base: String, token: String, body: JSONObject): JSONObject =
        call(base, "POST", "/api/students", token, body)

    fun updateStudent(base: String, token: String, serverId: String, body: JSONObject): JSONObject =
        call(base, "PUT", "/api/students/" + enc(serverId), token, body)

    fun deleteStudent(base: String, token: String, serverId: String): JSONObject =
        call(base, "DELETE", "/api/students/" + enc(serverId), token, null)

    /** clientId = local payment id; the server dedupes retries on it, so an
     *  offline-queue retry can never double-collect. The returned receiptNo
     *  is authoritative and replaces the local provisional number. */
    fun collect(base: String, token: String, studentServerId: String, amount: Int,
                method: String, utr: String, clientId: String): JSONObject =
        call(base, "POST", "/api/collect", token, JSONObject()
            .put("studentId", studentServerId).put("amount", amount)
            .put("method", method).put("utr", utr).put("clientId", clientId))


    fun payments(base: String, token: String, year: String): JSONObject =
        call(base, "GET", "/api/payments?year=$year", token, null)

    fun adminSupport(base: String, token: String): JSONObject =
        call(base, "GET", "/api/admin/support", token, null)

    fun adminActivityUsers(base: String, token: String): JSONObject =
        call(base, "GET", "/api/admin/activity/users", token, null)

    fun adminActivityUser(base: String, token: String, userId: String): JSONObject =
        call(base, "GET", "/api/admin/activity/users/" + enc(userId), token, null)

    private fun enc(v: String): String = java.net.URLEncoder.encode(v, "UTF-8")

    fun ocr(base: String, token: String): JSONObject =
        call(base, "POST", "/api/import/ocr", token, JSONObject())

    fun supportMessage(base: String, token: String, body: JSONObject): JSONObject =
        call(base, "POST", "/api/support/messages", token, body)

    fun supportTicket(base: String, token: String, body: JSONObject): JSONObject =
        call(base, "POST", "/api/support/tickets", token, body)

    fun supportTickets(base: String, token: String): JSONObject =
        call(base, "GET", "/api/admin/support", token, null)

    fun resolveTicket(base: String, token: String, id: String): JSONObject =
        call(base, "POST", "/api/admin/support/tickets/$id/resolve", token, JSONObject())

    fun adminNotification(base: String, token: String, body: JSONObject): JSONObject =
        call(base, "POST", "/api/admin/notifications", token, body)

    /** Short timeout: launch must never hang on an unreachable server. */
    fun appConfig(base: String, token: String): JSONObject =
        call(base, "GET", "/api/app-config", token, null, connectMs = 4000, readMs = 5000)

    fun pushAppConfig(base: String, token: String, body: JSONObject): JSONObject =
        call(base, "POST", "/api/admin/app-config", token, body)

    fun forcePasswordReset(base: String, token: String, email: String): JSONObject =
        call(base, "POST", "/api/admin/users/" + java.net.URLEncoder.encode(email, "UTF-8") + "/force-password-reset", token, JSONObject())

    fun forcePinReset(base: String, token: String, email: String): JSONObject =
        call(base, "POST", "/api/admin/users/" + java.net.URLEncoder.encode(email, "UTF-8") + "/force-pin-reset", token, JSONObject())

    fun fcmRegister(base: String, token: String, body: JSONObject): JSONObject =
        call(base, "POST", "/api/fcm/register", token, body, connectMs = 4000, readMs = 5000)

    fun fcmUnregister(base: String, token: String, body: JSONObject): JSONObject =
        call(base, "POST", "/api/fcm/unregister", token, body, connectMs = 4000, readMs = 5000)

    fun supportReply(base: String, token: String, kind: String, id: String, message: String): JSONObject =
        call(base, "POST", "/api/admin/support/" + enc(kind) + "/" + enc(id) + "/reply",
            token, JSONObject().put("message", message))

    fun activityEvent(base: String, token: String, body: JSONObject): JSONObject =
        call(base, "POST", "/api/activity/events", token, body, connectMs = 4000, readMs = 5000)
}
