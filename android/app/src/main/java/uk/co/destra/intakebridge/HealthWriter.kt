package uk.co.destra.intakebridge

import android.content.Context
import android.util.Base64
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.MealType
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Mass
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Turns the Intake Ledger payload into Health Connect records.
 *
 * Payload (base64url-encoded JSON):
 * {"v":1,"days":[{"date":"2026-12-10","meals":[{"type":"food"|"exercise","name":"Lunch",
 *    "items":[{"name":"...","qty":"...","kcal":0,"protein":0,"carbs":0,"fat":0,"satfat":0,
 *              "fibre":0,"sugar":0,"sodium":0,"minutes":0}]}]}]}
 *
 * Each day is written as a whole: this app's own records for that calendar day are deleted
 * first, then the day is re-inserted. That makes every send idempotent and carries edits and
 * deletions across without tracking ids.
 */
object HealthWriter {

    val PERMISSIONS: Set<String> = setOf(
        HealthPermission.getWritePermission(NutritionRecord::class),
        HealthPermission.getWritePermission(ExerciseSessionRecord::class),
        HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class),
    )

    fun available(context: Context): Int = HealthConnectClient.getSdkStatus(context)

    fun decode(b64: String): JSONObject {
        val bytes = Base64.decode(b64, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return JSONObject(String(bytes, Charsets.UTF_8))
    }

    data class Result(val days: Int, val foods: Int, val workouts: Int)

    suspend fun writeDays(client: HealthConnectClient, payload: JSONObject): Result {
        val zone = ZoneId.systemDefault()
        val days = payload.optJSONArray("days") ?: JSONArray()
        var foods = 0
        var workouts = 0
        for (d in 0 until days.length()) {
            val day = days.getJSONObject(d)
            val date = LocalDate.parse(day.getString("date"))
            val dayStart = date.atStartOfDay(zone).toInstant()
            val dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant()
            val range = TimeRangeFilter.between(dayStart, dayEnd)

            // Clear this app's records for the day (Health Connect only deletes our own).
            client.deleteRecords(NutritionRecord::class, range)
            client.deleteRecords(ExerciseSessionRecord::class, range)
            client.deleteRecords(ActiveCaloriesBurnedRecord::class, range)

            val records = mutableListOf<Record>()
            val meals = day.optJSONArray("meals") ?: JSONArray()
            val slotUse = mutableMapOf<String, Int>()
            var exerciseClock = date.atTime(LocalTime.of(6, 30)).atZone(zone)

            for (m in 0 until meals.length()) {
                val meal = meals.getJSONObject(m)
                val items = meal.optJSONArray("items") ?: JSONArray()
                if (meal.optString("type") == "exercise") {
                    for (i in 0 until items.length()) {
                        val it = items.getJSONObject(i)
                        val minutes = it.optInt("minutes", 30).coerceIn(1, 600)
                        val start = exerciseClock
                        val end = start.plusMinutes(minutes.toLong())
                        exerciseClock = end.plusMinutes(1)
                        records += exerciseRecords(it, start, end, date, m, i)
                        workouts++
                    }
                } else {
                    val mealName = meal.optString("name", "Meal")
                    val slot = slotFor(mealName)
                    val n = slotUse.getOrDefault(slot.key, 0)
                    slotUse[slot.key] = n + items.length().coerceAtLeast(1)
                    var t = date.atTime(slot.time).atZone(zone).plusMinutes(n.toLong() * 2)
                    for (i in 0 until items.length()) {
                        val it = items.getJSONObject(i)
                        records += nutritionRecord(it, slot.mealType, t, t.plusMinutes(1))
                        t = t.plusMinutes(2)
                        foods++
                    }
                }
            }
            // Health Connect accepts batches; keep them modest.
            records.chunked(500).forEach { client.insertRecords(it) }
        }
        return Result(days.length(), foods, workouts)
    }

    private data class Slot(val key: String, val time: LocalTime, val mealType: Int)

    private fun slotFor(name: String): Slot {
        val n = name.lowercase()
        return when {
            "breakfast" in n -> Slot("b", LocalTime.of(8, 0), MealType.MEAL_TYPE_BREAKFAST)
            "lunch" in n -> Slot("l", LocalTime.of(13, 0), MealType.MEAL_TYPE_LUNCH)
            "dinner" in n || "supper" in n -> Slot("d", LocalTime.of(19, 30), MealType.MEAL_TYPE_DINNER)
            "drink" in n -> Slot("k", LocalTime.of(21, 0), MealType.MEAL_TYPE_SNACK)
            else -> Slot("s", LocalTime.of(16, 0), MealType.MEAL_TYPE_SNACK)
        }
    }

    private fun g(o: JSONObject, k: String): Mass? {
        val v = o.optDouble(k, Double.NaN)
        return if (v.isNaN() || v < 0) null else Mass.grams(v)
    }

    private fun nutritionRecord(it: JSONObject, mealType: Int, start: ZonedDateTime, end: ZonedDateTime): NutritionRecord {
        val kcal = it.optDouble("kcal", 0.0).coerceAtLeast(0.0)
        val sodium = it.optDouble("sodium", Double.NaN)
        val qty = it.optString("qty", "")
        val label = it.optString("name", "Food") + if (qty.isNotBlank()) " ($qty)" else ""
        return NutritionRecord(
            startTime = start.toInstant(),
            startZoneOffset = start.offset,
            endTime = end.toInstant(),
            endZoneOffset = end.offset,
            metadata = Metadata.manualEntry(),
            energy = Energy.kilocalories(kcal),
            protein = g(it, "protein"),
            totalCarbohydrate = g(it, "carbs"),
            totalFat = g(it, "fat"),
            saturatedFat = g(it, "satfat"),
            dietaryFiber = g(it, "fibre"),
            sugar = g(it, "sugar"),
            sodium = if (sodium.isNaN() || sodium < 0) null else Mass.milligrams(sodium),
            name = label.take(100),
            mealType = mealType,
        )
    }

    private fun exerciseRecords(it: JSONObject, start: ZonedDateTime, end: ZonedDateTime, date: LocalDate, m: Int, i: Int): List<Record> {
        val name = it.optString("name", "Exercise")
        val kcal = it.optDouble("kcal", 0.0).coerceAtLeast(0.0)
        val out = mutableListOf<Record>(
            ExerciseSessionRecord(
                startTime = start.toInstant(),
                startZoneOffset = start.offset,
                endTime = end.toInstant(),
                endZoneOffset = end.offset,
                metadata = Metadata.manualEntry(),
                exerciseType = exerciseType(name),
                title = name.take(100),
                notes = it.optString("qty", "").take(200).ifBlank { null },
            )
        )
        if (kcal > 0) {
            out += ActiveCaloriesBurnedRecord(
                startTime = start.toInstant(),
                startZoneOffset = start.offset,
                endTime = end.toInstant(),
                endZoneOffset = end.offset,
                energy = Energy.kilocalories(kcal),
                metadata = Metadata.manualEntry(),
            )
        }
        return out
    }

    private fun exerciseType(name: String): Int {
        val n = name.lowercase()
        return when {
            "weight" in n || "gym" in n || "lift" in n -> ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING
            "strength" in n || "resistance" in n -> ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
            "run" in n || "jog" in n -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
            "walk" in n -> ExerciseSessionRecord.EXERCISE_TYPE_WALKING
            "hike" in n -> ExerciseSessionRecord.EXERCISE_TYPE_HIKING
            "cycl" in n || "bike" in n || "spin" in n -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING
            "swim" in n -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL
            "yoga" in n -> ExerciseSessionRecord.EXERCISE_TYPE_YOGA
            else -> ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
        }
    }
}
