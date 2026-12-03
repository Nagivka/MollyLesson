package ua.nagivka.mollylesson.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Lesson(
    val id: String,
    val subject: String,
    val dayOfWeek: Int,
    val start: String,
    val end: String,
    val room: String = "",
    val teacher: String = "",
    val homework: String = "",
    val source: String = "manual",
    val date: String? = null,
)

data class BilimAccount(
    val accessToken: String,
    val refreshToken: String,
    val schoolId: Int,
    val eduYear: Int,
    val studentSchoolUuid: String,
    val studentName: String,
    val schoolName: String,
    val groupName: String,
)

/** Encrypts private schedule data and BilimClass session tokens with an Android Keystore key. */
private class SecureVault(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("mollylesson_private_v1", Context.MODE_PRIVATE)

    fun read(name: String): String? = runCatching {
        val stored = preferences.getString(name, null) ?: return null
        val parts = stored.split(':', limit = 2)
        require(parts.size == 2)
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }.getOrNull()

    fun write(name: String, value: String?) {
        if (value == null) {
            preferences.edit().remove(name).commit()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getKey())
        val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val packed = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        check(preferences.edit().putString(name, packed).commit())
    }

    private fun getKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEY_ALIAS = "mollylesson.schedule.v1"
    }
}

class ScheduleStore(context: Context) {
    private val appContext = context.applicationContext
    private val vault = SecureVault(appContext)
    private val status = appContext.getSharedPreferences("mollylesson_status_v1", Context.MODE_PRIVATE)

    fun allLessons(): List<Lesson> = readLessons("lessons")

    fun lessonsFor(dateIso: String, dayOfWeek: Int): List<Lesson> = allLessons()
        .filter { lesson ->
            if (lesson.source == SOURCE_BILIMCLASS) lesson.date == dateIso
            else lesson.dayOfWeek == dayOfWeek
        }
        .sortedWith(compareBy<Lesson>({ it.start.ifBlank { "99:99" } }, { it.subject }))

    fun replaceBilimClassLessons(lessons: List<Lesson>) {
        val manual = readLessons("manual_lessons")
        vault.write("manual_lessons", encodeLessons(manual))
        vault.write("bilim_lessons", encodeLessons(lessons.map { it.copy(source = SOURCE_BILIMCLASS) }))
        vault.write("lessons", encodeLessons(manual + lessons.map { it.copy(source = SOURCE_BILIMCLASS) }))
    }

    fun saveManualLesson(lesson: Lesson) {
        val manual = readLessons("manual_lessons").filterNot { it.id == lesson.id } +
            lesson.copy(source = "manual", date = null)
        saveManualAndMerge(manual)
    }

    fun deleteManualLesson(id: String) {
        saveManualAndMerge(readLessons("manual_lessons").filterNot { it.id == id })
    }

    private fun saveManualAndMerge(manual: List<Lesson>) {
        val remote = readLessons("bilim_lessons")
        vault.write("manual_lessons", encodeLessons(manual))
        vault.write("lessons", encodeLessons(manual + remote))
    }

    fun account(): BilimAccount? = runCatching {
        val json = vault.read("bilim_account")?.let(::JSONObject) ?: return null
        BilimAccount(
            accessToken = json.getString("accessToken"),
            refreshToken = json.optString("refreshToken"),
            schoolId = json.getInt("schoolId"),
            eduYear = json.getInt("eduYear"),
            studentSchoolUuid = json.getString("studentSchoolUuid"),
            studentName = json.optString("studentName"),
            schoolName = json.optString("schoolName"),
            groupName = json.optString("groupName"),
        )
    }.getOrNull()

    fun saveAccount(account: BilimAccount) {
        vault.write(
            "bilim_account",
            JSONObject()
                .put("accessToken", account.accessToken)
                .put("refreshToken", account.refreshToken)
                .put("schoolId", account.schoolId)
                .put("eduYear", account.eduYear)
                .put("studentSchoolUuid", account.studentSchoolUuid)
                .put("studentName", account.studentName)
                .put("schoolName", account.schoolName)
                .put("groupName", account.groupName)
                .toString(),
        )
    }

    fun disconnect() {
        vault.write("bilim_account", null)
        vault.write("bilim_lessons", null)
        vault.write("lessons", encodeLessons(readLessons("manual_lessons")))
        status.edit().remove("last_sync").remove("sync_error").apply()
    }

    fun lastSyncMillis(): Long = status.getLong("last_sync", 0L)
    fun syncError(): String? = status.getString("sync_error", null)

    fun markSynced() {
        status.edit().putLong("last_sync", System.currentTimeMillis()).remove("sync_error").apply()
    }

    fun markSyncError(message: String) {
        status.edit().putString("sync_error", message.take(240)).apply()
    }

    private fun readLessons(key: String): List<Lesson> = runCatching {
        val raw = vault.read(key) ?: return emptyList()
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            Lesson(
                id = item.optString("id").ifBlank { "lesson-$index" },
                subject = item.optString("subject"),
                dayOfWeek = item.optInt("dayOfWeek", 1).coerceIn(1, 7),
                start = item.optString("start"),
                end = item.optString("end"),
                room = item.optString("room"),
                teacher = item.optString("teacher"),
                homework = item.optString("homework"),
                source = item.optString("source", "manual"),
                date = item.optString("date").takeIf(String::isNotBlank),
            )
        }
    }.getOrDefault(emptyList())

    private fun encodeLessons(lessons: List<Lesson>): String = JSONArray().apply {
        lessons.forEach { lesson ->
            put(
                JSONObject()
                    .put("id", lesson.id)
                    .put("subject", lesson.subject)
                    .put("dayOfWeek", lesson.dayOfWeek)
                    .put("start", lesson.start)
                    .put("end", lesson.end)
                    .put("room", lesson.room)
                    .put("teacher", lesson.teacher)
                    .put("homework", lesson.homework)
                    .put("source", lesson.source)
                    .put("date", lesson.date ?: ""),
            )
        }
    }.toString()

    companion object {
        const val SOURCE_BILIMCLASS = "bilimclass"
    }
}
