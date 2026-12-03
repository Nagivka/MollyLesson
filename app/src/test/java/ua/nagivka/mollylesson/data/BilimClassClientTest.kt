package ua.nagivka.mollylesson.data

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.Assert.fail
import org.json.JSONObject

class BilimClassClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: BilimClassClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = BilimClassClient(server.url("/").toString().trimEnd('/'))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun loginSendsCredentialsOnlyToExpectedLoginRequestAndParsesStudentProfile() {
        server.enqueue(jsonResponse("""
            {
              "success": true,
              "access_token": "test-access-token",
              "refresh_token": "test-refresh-token",
              "user_info": {
                "school_id": 72,
                "studentInfo": { "studentSchoolUuid": "student-uuid", "fullname": "Тестовый ученик" },
                "school": { "name": "Тестовая школа", "eduYears": [{ "isCurrent": true, "eduYear": 2026, "schoolId": 72 }] },
                "group": { "name": "7 А" }
              }
            }
        """))

        val account = client.login("  test_student  ", "synthetic-test-password", 2026, "test-device")
        val request = server.takeRequest()

        assertEquals("/api/v2/os/login", request.path)
        assertEquals("test-device", request.getHeader("x-mathrix"))
        val requestJson = JSONObject(request.body.readUtf8())
        assertEquals("test_student", requestJson.getString("login"))
        assertEquals("synthetic-test-password", requestJson.getString("password"))
        assertEquals("test-access-token", account.accessToken)
        assertEquals("student-uuid", account.studentSchoolUuid)
        assertEquals("Тестовый ученик", account.studentName)
        assertEquals("Тестовая школа", account.schoolName)
        assertEquals("7 А", account.groupName)
        assertEquals(72, account.schoolId)
    }

    @Test
    fun scheduleParsesDateTimesSubjectRoomTeacherAndHomework() {
        server.enqueue(jsonResponse("""
            {
              "data": {
                "days": [{
                  "dateFormat": "03.12.2026",
                  "schedule": [{
                    "uuid": "lesson-1",
                    "label": "Математика",
                    "timeslot": "8:00 - 8:45",
                    "cabinet": "24",
                    "teacherFio": "Иванова А.А.",
                    "homeworkBody": "Страница 12"
                  }]
                }]
              }
            }
        """))
        val account = BilimAccount("token", "refresh", 72, 2026, "student-uuid", "Name", "School", "7 A")

        val lessons = client.fetchWeek(account, java.time.LocalDate.parse("2026-12-03"))
        val request = server.takeRequest()
        val lesson = lessons.single()

        assertEquals("/api/v4/os/clientoffice/schedule?schoolId=72&eduYear=2026&studentSchoolUuid=student-uuid&date=03.12.2026", request.path)
        assertEquals("Bearer token", request.getHeader("Authorization"))
        assertEquals("Математика", lesson.subject)
        assertEquals("8:00", lesson.start)
        assertEquals("8:45", lesson.end)
        assertEquals("24", lesson.room)
        assertEquals("Иванова А.А.", lesson.teacher)
        assertEquals("Страница 12", lesson.homework)
        assertEquals("2026-12-03", lesson.date)
        assertEquals(ScheduleStore.SOURCE_BILIMCLASS, lesson.source)
    }

    @Test
    fun captchaResponseIsExplainedAndNeverMarkedForAutomaticRetry() {
        server.enqueue(jsonResponse("""
            { "success": false, "message": "Не удалось подтвердить, что вы не робот. Обновите страницу и попробуйте ещё раз." }
        """))

        val error = try {
            client.login("test_student", "synthetic-test-password", 2026, "test-device")
            fail("Expected the verification challenge to be reported")
            return
        } catch (exception: BilimClassException) {
            exception
        }

        assertTrue(error.needsHumanVerification)
        assertFalse(error.retryable)
        assertTrue(error.message.orEmpty().contains("не может пройти CAPTCHA автоматически"))
    }

    @Test
    fun htmlBotChallengeIsDetectedBeforeGenericForbiddenResponse() {
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .addHeader("Content-Type", "text/html; charset=utf-8")
                .setBody("<html><title>Checking your browser</title><div class='cf-turnstile'></div></html>"),
        )
        val account = BilimAccount("token", "", 72, 2026, "student-uuid", "Name", "School", "7 A")

        val error = try {
            client.fetchWeek(account)
            fail("Expected the HTML verification challenge to be reported")
            return
        } catch (exception: BilimClassException) {
            exception
        }

        assertTrue(error.needsHumanVerification)
        assertFalse(error.retryable)
    }

    @Test
    fun expiredSessionIsMarkedAsLoginRequired() {
        server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
        val account = BilimAccount("expired", "", 72, 2026, "student-uuid", "Name", "School", "7 A")

        val error = try {
            client.fetchWeek(account)
            fail("Expected a 401 to require sign-in")
            return
        } catch (exception: BilimClassException) {
            exception
        }

        assertTrue(error.needsLogin)
        assertFalse(error.retryable)
    }

    @Test
    fun rateLimitProvidesWaitGuidanceAndCanRetryLater() {
        server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "90").setBody("{}"))
        val account = BilimAccount("token", "", 72, 2026, "student-uuid", "Name", "School", "7 A")

        val error = try {
            client.fetchWeek(account)
            fail("Expected rate limiting to be reported")
            return
        } catch (exception: BilimClassException) {
            exception
        }

        assertFalse(error.retryable)
        assertTrue(error.message.orEmpty().contains("90 сек"))
    }

    private fun jsonResponse(body: String) = MockResponse()
        .setResponseCode(200)
        .addHeader("Content-Type", "application/json; charset=utf-8")
        .setBody(body.trimIndent())
}
