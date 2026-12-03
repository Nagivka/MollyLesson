package ua.nagivka.mollylesson.data

import androidx.core.content.edit
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.time.DayOfWeek
import java.util.UUID
import java.util.concurrent.TimeUnit

class BilimClassException(
    message: String,
    val needsLogin: Boolean = false,
    val needsHumanVerification: Boolean = false,
    val retryable: Boolean = true,
) : IOException(message)

class BilimClassClient(
    private val baseUrl: String = BASE_URL,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build(),
) {

    fun login(login: String, password: String, eduYear: Int, deviceId: String): BilimAccount {
        val body = JSONObject()
            .put("login", login.trim())
            .put("password", password)
            .put("eduYear", eduYear)
            .toString()
            .toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/v2/os/login")
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .header("x-localization", "ru")
            .header("x-mathrix", deviceId)
            .post(body)
            .build()

        val root = execute(request)
        humanVerificationException(root.toString())?.let { throw it }
        if (!root.optBoolean("success", root.has("access_token"))) {
            throw BilimClassException(extractMessage(root) ?: "BilimClass не принял данные для входа.")
        }
        val profile = root.optJSONObject("user_info")
            ?: throw BilimClassException("BilimClass вернул неполный профиль.")
        val student = profile.optJSONObject("studentInfo")
            ?: throw BilimClassException("В аккаунте не найден профиль ученика BilimClass.")
        val school = profile.optJSONObject("school")
        val schoolId = profile.optInt("school_id", 0).takeIf { it > 0 }
            ?: school?.optJSONArray("eduYears")?.let { years ->
                (0 until years.length()).mapNotNull { years.optJSONObject(it) }
                    .firstOrNull { it.optBoolean("isCurrent") }
                    ?.optInt("schoolId", 0)
            }?.takeIf { it > 0 }
            ?: throw BilimClassException("Не удалось определить школу для этого аккаунта.")
        val studentUuid = student.optString("studentSchoolUuid")
        if (studentUuid.isBlank()) {
            throw BilimClassException(
                "Этот аккаунт не содержит профиль ученика. Войдите с логином ученика BilimClass.",
            )
        }

        val currentEduYear = school?.optJSONArray("eduYears")?.let { years ->
            (0 until years.length()).mapNotNull { years.optJSONObject(it) }
                .firstOrNull { it.optBoolean("isCurrent") }
                ?.optInt("eduYear", eduYear)
        } ?: eduYear
        val fullName = student.optString("fullname").ifBlank {
            listOf(profile.optString("firstname"), profile.optString("surname"))
                .filter(String::isNotBlank).joinToString(" ")
        }
        val group = profile.optJSONObject("group")?.optString("name").orEmpty()

        return BilimAccount(
            accessToken = root.optString("access_token"),
            refreshToken = root.optString("refresh_token"),
            schoolId = schoolId,
            eduYear = currentEduYear,
            studentSchoolUuid = studentUuid,
            studentName = fullName,
            schoolName = school?.optString("name").orEmpty(),
            groupName = group,
        ).also {
            if (it.accessToken.isBlank()) throw BilimClassException("В ответе BilimClass нет токена входа.")
        }
    }

    fun fetchWeek(account: BilimAccount, date: LocalDate = LocalDate.now()): List<Lesson> {
        val url = "${baseUrl.trimEnd('/')}/api/v4/os/clientoffice/schedule".toHttpUrl().newBuilder()
            .addQueryParameter("schoolId", account.schoolId.toString())
            .addQueryParameter("eduYear", account.eduYear.toString())
            .addQueryParameter("studentSchoolUuid", account.studentSchoolUuid)
            .addQueryParameter("date", date.format(API_DATE))
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Authorization", "Bearer ${account.accessToken}")
            .header("x-localization", "ru")
            .header("x-school-id", account.schoolId.toString())
            .get()
            .build()

        val root = execute(request)
        val data = root.optJSONObject("data")
            ?: throw BilimClassException("Расписание BilimClass пришло в незнакомом формате.")
        val days = data.optJSONArray("days")
            ?: throw BilimClassException("BilimClass не вернул список дней расписания.")
        val defaultMonday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val result = mutableListOf<Lesson>()

        for (dayIndex in 0 until days.length()) {
            val day = days.optJSONObject(dayIndex) ?: continue
            val localDate = parseApiDate(day.optString("dateFormat")) ?: defaultMonday.plusDays(dayIndex.toLong())
            val entries = day.optJSONArray("schedule") ?: JSONArray()
            for (lessonIndex in 0 until entries.length()) {
                val entry = entries.optJSONObject(lessonIndex) ?: continue
                val interval = TIME_RANGE.find(entry.optString("timeslot"))
                val remoteId = entry.optString("uuid").ifBlank { "$dayIndex-$lessonIndex" }
                result += Lesson(
                    id = "bc-${localDate}-$remoteId",
                    subject = entry.optString("label").ifBlank { "Урок" },
                    dayOfWeek = localDate.dayOfWeek.value,
                    start = interval?.groupValues?.getOrNull(1).orEmpty(),
                    end = interval?.groupValues?.getOrNull(2).orEmpty(),
                    room = entry.optString("cabinet"),
                    teacher = entry.optString("teacherFio"),
                    homework = entry.optString("homeworkBody"),
                    source = ScheduleStore.SOURCE_BILIMCLASS,
                    date = localDate.toString(),
                )
            }
        }
        return result
    }

    private fun execute(request: Request): JSONObject {
        try {
            http.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(body) }.getOrNull()
                humanVerificationException(body)?.let { throw it }
                if (!response.isSuccessful) {
                    if (response.code == 401) {
                        throw BilimClassException(
                            "Сессия BilimClass истекла. Войдите снова.",
                            needsLogin = true,
                            retryable = false,
                        )
                    }
                    val explanation = json?.let(::extractMessage)
                    if (response.code == 403) {
                        throw BilimClassException(
                            explanation ?: "BilimClass отклонил запрос. Проверьте вход на официальном сайте и попробуйте позже.",
                            retryable = false,
                        )
                    }
                    if (response.code == 429) {
                        val wait = response.header("Retry-After")?.toLongOrNull()?.coerceIn(1, 3600)
                        val message = if (wait == null) {
                            "BilimClass временно ограничил частоту запросов. Подождите и попробуйте позже."
                        } else {
                            "BilimClass временно ограничил частоту запросов. Повторите через $wait сек."
                        }
                        // Do not automatically repeat rate-limited requests; wait for the server's window.
                        throw BilimClassException(message, retryable = false)
                    }
                    throw BilimClassException(
                        explanation ?: "BilimClass ответил с ошибкой (${response.code}).",
                        retryable = response.code >= 500,
                    )
                }
                return json ?: throw BilimClassException("BilimClass вернул пустой или некорректный ответ.")
            }
        } catch (error: BilimClassException) {
            throw error
        } catch (_: IOException) {
            throw BilimClassException("Нет связи с BilimClass. Проверьте интернет и попробуйте ещё раз.")
        }
    }

    private fun humanVerificationException(responseBody: String): BilimClassException? {
        val lowered = responseBody.lowercase()
        val challengeDetected = listOf(
            "captcha",
            "recaptcha",
            "smartcaptcha",
            "не удалось подтвердить",
            "не робот",
            "проверку на робота",
            "verify you are human",
            "verify that you are human",
            "checking your browser",
            "cf-challenge",
            "cf-turnstile",
            "challenge-platform",
        ).any(lowered::contains)
        if (!challengeDetected) return null
        return BilimClassException(
            "BilimClass включил проверку «не робот». MollyLesson не может пройти CAPTCHA автоматически: это ограничение входа BilimClass. Проверьте вход на официальном сайте. Если официальное приложение или сайт тоже не пускают, смените пароль и обратитесь в поддержку BilimClass.",
            needsHumanVerification = true,
            retryable = false,
        )
    }

    private fun extractMessage(json: JSONObject): String? = sequenceOf(
        json.optString("message"),
        json.optString("error"),
        json.optJSONObject("data")?.optString("message").orEmpty(),
    ).firstOrNull { it.isNotBlank() && it != "null" }?.take(180)

    private fun parseApiDate(value: String): LocalDate? = runCatching {
        LocalDate.parse(value, API_DATE)
    }.getOrNull()

    companion object {
        private const val BASE_URL = "https://api.bilimclass.kz"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val API_DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu")
        private val TIME_RANGE = Regex("((?:[01]?\\d|2[0-3]):[0-5]\\d)\\s*[-–—]\\s*((?:[01]?\\d|2[0-3]):[0-5]\\d)")

        fun newDeviceId(context: android.content.Context): String {
            val prefs = context.applicationContext.getSharedPreferences("mollylesson_device_v1", 0)
            return prefs.getString("mathrix", null) ?: UUID.randomUUID().toString().also {
                prefs.edit { putString("mathrix", it) }
            }
        }
    }
}
