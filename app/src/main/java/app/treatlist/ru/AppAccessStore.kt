package app.treatlist.ru

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class AppAccessGroup(
    val id: String,
    val packages: Set<String>,
    val remainingMillis: Long,
    val lastTickElapsedRealtime: Long = 0L
)

object AppAccessStore {

    private const val PREFS = "workshop_app_control"
    private const val KEY = "access_groups"

    @Synchronized
    fun getGroups(context: Context): List<AppAccessGroup> {
        return runCatching {
            val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY, "[]") ?: "[]"
            val array = JSONArray(raw)

            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val packagesArray = item.optJSONArray("packages") ?: JSONArray()
                val packages = (0 until packagesArray.length())
                    .map { packagesArray.optString(it) }
                    .filter { it.isNotBlank() }
                    .toSet()

                if (packages.isEmpty()) return@mapNotNull null

                AppAccessGroup(
                    id = item.optString("id", UUID.randomUUID().toString()),
                    packages = packages,
                    remainingMillis = item.optLong("remainingMillis").coerceAtLeast(0L),
                    lastTickElapsedRealtime = item.optLong("lastTickElapsedRealtime").coerceAtLeast(0L)
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveGroups(context: Context, groups: List<AppAccessGroup>) {
        val array = JSONArray().apply {
            groups.forEach { group ->
                put(
                    JSONObject()
                        .put("id", group.id)
                        .put("packages", JSONArray(group.packages))
                        .put("remainingMillis", group.remainingMillis.coerceAtLeast(0L))
                        .put("lastTickElapsedRealtime", group.lastTickElapsedRealtime.coerceAtLeast(0L))
                )
            }
        }

        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, array.toString())
            .apply()
    }

    @Synchronized
    fun addTime(context: Context, packages: Set<String>, minutes: Int) {
        val cleanPackages = packages.filter { it.isNotBlank() }.toSet()
        if (cleanPackages.isEmpty() || minutes <= 0) return

        val groups = getGroups(context).toMutableList()
        val addedMillis = minutes.toLong() * 60_000L
        val existingIndex = groups.indexOfFirst { it.packages == cleanPackages }

        if (existingIndex >= 0) {
            val old = groups[existingIndex]
            groups[existingIndex] = old.copy(
                remainingMillis = old.remainingMillis + addedMillis
            )
        } else {
            groups.add(
                AppAccessGroup(
                    id = UUID.randomUUID().toString(),
                    packages = cleanPackages,
                    remainingMillis = addedMillis
                )
            )
        }

        saveGroups(context, groups)
    }

    @Synchronized
    fun consumeTime(context: Context, packageName: String, elapsedMillis: Long): Long {
        if (elapsedMillis <= 0L) {
            return getGroupForPackage(context, packageName)?.remainingMillis ?: 0L
        }

        val groups = getGroups(context).toMutableList()
        val index = groups.indexOfFirst { packageName in it.packages && it.remainingMillis > 0L }

        if (index < 0) return 0L

        val updated = groups[index].copy(
            remainingMillis = (groups[index].remainingMillis - elapsedMillis)
                .coerceAtLeast(0L)
        )
        groups[index] = updated
        saveGroups(context, groups)
        return updated.remainingMillis
    }

    fun getGroupForPackage(context: Context, packageName: String): AppAccessGroup? {
        return getGroups(context).firstOrNull {
            packageName in it.packages && it.remainingMillis > 0L
        }
    }
}
