package app.foodlog

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Food(
    val name: String, val grams: Double?, val kcal: Double,
    val protein: Double, val carbs: Double, val fat: Double,
)
data class AiResult(val items: List<Food>, val skipped: List<String>, val cutOff: Boolean, val notes: List<String>, val lookups: List<Lookup>)
/** A packaged food the built-in table doesn't have. */
data class Lookup(val item: Int, val url: String)
data class AiRequest(val urls: List<String>, val body: String)
data class Entry(val id: Long, val meal: Int, val food: Food)
data class Meal(val kcal: Double, val target: Double?, val entries: List<Entry>)
data class Macros(val protein: Double, val carbs: Double, val fat: Double)
data class Exercise(val total: Double, val manual: Double, val synced: Double, val steps: Double?, val estimated: Boolean)
enum class HealthState { MISSING, DISCONNECTED, CONNECTED }
data class Goals(val maintenance: Double?, val target: Double?)
data class Profile(val male: Boolean, val birthYear: Int, val height: Double, val activity: Int, val goal: Int)
data class Plan(val goals: Goals, val note: String?)
data class Weight(val date: String, val kg: Double)
data class Progress(
    val kcal: List<Double>, val average: Double?, val averageProtein: Double?,
    val logged: Int, val streak: Int, val weights: List<Weight>, val target: Double?,
)
data class Day(
    val meals: List<Meal>, val kcal: Double, val exercise: Exercise,
    val grams: Macros, val percent: Macros, val macroTargets: Macros?,
    val fatToProtein: Double?, val deficit: Double?, val remaining: Double?, val goals: Goals,
)

/** Typed wrapper around the Rust library (core/). All logic lives there. */
object Core {
    init { System.loadLibrary("foodcore") }

    @JvmStatic private external fun call(json: String): String

    private fun send(cmd: String, vararg args: Pair<String, Any?>): Any? {
        val req = JSONObject().put("cmd", cmd)
        args.forEach { (k, v) -> req.put(k, v ?: JSONObject.NULL) }
        val res = JSONObject(call(req.toString()))
        if (res.has("error")) error(res.getString("error"))
        return res.opt("ok")
    }

    fun open(context: Context) { send("open", "path" to context.getDatabasePath("food.db").also { it.parentFile?.mkdirs() }.path) }
    fun setLanguage(turkish: Boolean) { send("set_language", "turkish" to turkish) }
    /** Returns the entry's id. */
    fun save(id: Long?, date: String, meal: Int, food: Food) = (send("save", "id" to id, "date" to date, "meal" to meal, "food" to food.json()) as Number).toLong()
    fun saveAll(date: String, meal: Int, foods: List<Food>): List<Long> =
        (send("save_all", "date" to date, "meal" to meal, "foods" to JSONArray(foods.map { it.json() })) as JSONArray).let { a -> List(a.length()) { a.getLong(it) } }
    fun delete(id: Long) { send("delete", "id" to id) }
    fun setExercise(date: String, kcal: Double) { send("set_exercise", "date" to date, "kcal" to kcal) }
    fun countSteps(boot: Int, value: Double, date: String, at: Long, dayStart: Long) {
        send("count_steps", "boot" to boot, "value" to value, "date" to date, "at" to at, "day_start" to dayStart)
    }
    fun setRecorded(date: String, steps: Int) { send("set_recorded", "date" to date, "steps" to steps) }
    fun setSynced(date: String, active: Double?, steps: Double?) { send("set_synced", "date" to date, "active" to active, "steps" to steps) }
    fun totals(dates: List<String>): List<Double> =
        (send("totals", "dates" to JSONArray(dates)) as JSONArray).let { a -> List(a.length()) { a.getDouble(it) } }
    fun setGoals(g: Goals) {
        send("set_goals", "goals" to JSONObject().put("maintenance", g.maintenance ?: JSONObject.NULL).put("target", g.target ?: JSONObject.NULL))
    }
    /** The packaged foods the app knows by itself. */
    fun loadProducts(tsv: String) { send("load_products", "tsv" to tsv) }
    fun photoRequest(jpegBase64: String) = (send("photo_request", "jpeg" to jpegBase64) as JSONObject).request()
    fun textRequest(name: String, grams: Double?) = (send("text_request", "name" to name, "grams" to grams) as JSONObject).request()
    private fun JSONObject.request() = AiRequest(getJSONArray("urls").let { a -> List(a.length()) { a.getString(it) } }, getString("body"))
    fun scale(food: Food, grams: Double) = (send("scale", "food" to food.json(), "grams" to grams) as JSONObject).food()

    fun portion(food: Food, times: Double) = (send("portion", "food" to food.json(), "times" to times) as JSONObject).food()
    /** Foods eaten before, most frequent first. */
    fun known(search: String, limit: Int) = (send("known", "search" to search, "limit" to limit) as JSONArray).objects().map { it.food() }
    fun csv() = send("csv") as String
    fun setWeight(date: String, kg: Double) { send("set_weight", "date" to date, "kg" to kg) }

    fun plan(p: Profile, kg: Double, year: Int): Plan {
        val r = send("plan", "profile" to p.json(), "kg" to kg, "year" to year) as JSONObject
        return Plan(r.getJSONObject("goals").goals(), if (r.isNull("note")) null else r.getString("note"))
    }
    fun savePlan(p: Profile, kg: Double, date: String, year: Int) { send("save_plan", "profile" to p.json(), "kg" to kg, "date" to date, "year" to year) }
    /** The saved profile and the latest weight. */
    fun profile(): Pair<Profile?, Double?> {
        val r = send("get_profile") as JSONObject
        return r.optJSONObject("profile")?.let {
            Profile(it.getBoolean("male"), it.getInt("birth_year"), it.getDouble("height"), it.getInt("activity"), it.getInt("goal"))
        } to r.num("kg")
    }
    fun progress(dates: List<String>): Progress {
        val r = send("progress", "dates" to JSONArray(dates)) as JSONObject
        return Progress(
            r.getJSONArray("kcal").let { a -> List(a.length()) { a.getDouble(it) } }, r.num("average"), r.num("average_protein"),
            r.getInt("logged"), r.getInt("streak"),
            r.getJSONArray("weights").objects().map { Weight(it.getString("date"), it.getDouble("kg")) }, r.num("target"),
        )
    }
    private fun Profile.json() = JSONObject().put("male", male).put("birth_year", birthYear).put("height", height).put("activity", activity).put("goal", goal)

    /** [found]: the web pages of an earlier result's lookups, by item. */
    fun readReply(status: Int, body: String, found: Collection<Pair<Int, String>>? = null): AiResult {
        val pages = found?.let { JSONArray(it.map { (item, page) -> JSONObject().put("item", item).put("body", page) }) }
        val r = send("read_reply", "status" to status, "body" to body, "found" to pages) as JSONObject
        return AiResult(
            r.getJSONArray("items").objects().map { it.food() },
            r.getJSONArray("skipped").let { a -> List(a.length()) { a.getString(it) } },
            r.getBoolean("cut_off"),
            r.getJSONArray("notes").let { a -> List(a.length()) { a.getString(it) } },
            r.getJSONArray("lookups").objects().map { Lookup(it.getInt("item"), it.getString("url")) },
        )
    }

    fun day(date: String): Day {
        val d = send("day", "date" to date) as JSONObject
        return Day(
            d.getJSONArray("meals").objects().map { m ->
                Meal(m.getDouble("kcal"), m.num("target"), m.getJSONArray("entries").objects().map { Entry(it.getLong("id"), it.getInt("meal"), it.food()) })
            },
            d.getDouble("kcal"),
            d.getJSONObject("exercise").let { Exercise(it.getDouble("total"), it.getDouble("manual"), it.getDouble("synced"), it.num("steps"), it.getBoolean("estimated")) },
            d.getJSONObject("grams").macros(), d.getJSONObject("percent").macros(), d.optJSONObject("macro_targets")?.macros(),
            d.num("fat_to_protein"), d.num("deficit"), d.num("remaining"),
            d.getJSONObject("goals").goals(),
        )
    }

    private fun Food.json() = JSONObject().put("name", name).put("grams", grams ?: JSONObject.NULL)
        .put("kcal", kcal).put("protein", protein).put("carbs", carbs).put("fat", fat)
    private fun JSONObject.food() = Food(
        getString("name"), num("grams"), getDouble("kcal"), getDouble("protein"), getDouble("carbs"), getDouble("fat"),
    )
    private fun JSONObject.goals() = Goals(num("maintenance"), num("target"))
    private fun JSONObject.macros() = Macros(getDouble("protein"), getDouble("carbs"), getDouble("fat"))
    private fun JSONObject.num(key: String) = if (isNull(key)) null else getDouble(key)
    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
}
