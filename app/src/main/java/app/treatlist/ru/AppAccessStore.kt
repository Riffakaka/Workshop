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

data class AppAccessGrant(
    val id: String,
    val ownedId: String,
    val rewardId: String,
    val title: String,
    val packages: Set<String>,
    val remainingMillis: Long,
    val activatedAt: Long? = null
) {
    val isActivated: Boolean get() = activatedAt != null
    val isExhausted: Boolean get() = isActivated && remainingMillis <= 0L
}

object AppAccessStore {

    private const val PREFS = "workshop_app_control"
    private const val GRANTS_KEY = "access_grants"
    private const val LEGACY_GROUPS_KEY = "access_groups"
    private const val MIGRATION_KEY = "access_groups_migrated_to_grants_v1"

    @Synchronized
    fun getGrants(context: Context): List<AppAccessGrant> {
        ensureMigrated(context)
        return readGrants(context)
    }

    private fun readGrants(context: Context): List<AppAccessGrant> = runCatching {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(GRANTS_KEY, "[]") ?: "[]"
        val array = JSONArray(raw)

        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val packagesArray = item.optJSONArray("packages") ?: JSONArray()
            val packages = (0 until packagesArray.length())
                .map { packagesArray.optString(it) }
                .filter { it.isNotBlank() }
                .toSet()

            if (packages.isEmpty()) return@mapNotNull null

            AppAccessGrant(
                id = item.optString("id").ifBlank {
                    UUID.randomUUID().toString()
                },
                ownedId = item.optString("ownedId"),
                rewardId = item.optString("rewardId"),
                title = item.optString("title", "Награда доступа"),
                packages = packages,
                remainingMillis = item.optLong("remainingMillis").coerceAtLeast(0L),
                activatedAt = if (item.isNull("activatedAt")) {
                    null
                } else {
                    item.optLong("activatedAt")
                }
            )
        }
    }.getOrDefault(emptyList())

    private fun writeGrants(context: Context, grants: List<AppAccessGrant>) {
        val array = JSONArray().apply {
            grants.forEach { grant ->
                put(
                    JSONObject()
                        .put("id", grant.id)
                        .put("ownedId", grant.ownedId)
                        .put("rewardId", grant.rewardId)
                        .put("title", grant.title)
                        .put("packages", JSONArray(grant.packages))
                        .put("remainingMillis", grant.remainingMillis.coerceAtLeast(0L))
                        .put("activatedAt", grant.activatedAt ?: JSONObject.NULL)
                )
            }
        }

        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(GRANTS_KEY, array.toString())
            .apply()
    }

    private fun ensureMigrated(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(MIGRATION_KEY, false)) return

        val oldRaw = prefs.getString(LEGACY_GROUPS_KEY, "[]") ?: "[]"

        val legacy = runCatching {
            val array = JSONArray(oldRaw)

            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val packagesArray = item.optJSONArray("packages") ?: JSONArray()
                val packages = (0 until packagesArray.length())
                    .map { packagesArray.optString(it) }
                    .filter { it.isNotBlank() }
                    .toSet()

                val remaining = item.optLong("remainingMillis").coerceAtLeast(0L)
                if (packages.isEmpty() || remaining <= 0L) {
                    return@mapNotNull null
                }

                val oldId = item.optString("id").ifBlank {
                    UUID.randomUUID().toString()
                }

                AppAccessGrant(
                    id = "legacy-$oldId",
                    ownedId = "",
                    rewardId = "",
                    title = "Старый запас доступа",
                    packages = packages,
                    remainingMillis = remaining,
                    activatedAt = 1L + index
                )
            }
        }.getOrDefault(emptyList())

        val alreadySaved = readGrants(context)
        writeGrants(context, alreadySaved + legacy)

        prefs.edit()
            .remove(LEGACY_GROUPS_KEY)
            .putBoolean(MIGRATION_KEY, true)
            .apply()
    }

    /** Создаёт отдельный неактивированный таймер для покупки в инвентаре. */
    @Synchronized
    fun addPendingGrant(
        context: Context,
        ownedId: String,
        rewardId: String,
        title: String,
        packages: Set<String>,
        minutes: Int
    ) {
        val cleanPackages = packages.filter { it.isNotBlank() }.toSet()
        if (ownedId.isBlank() || cleanPackages.isEmpty() || minutes <= 0) return

        val grants = getGrants(context).toMutableList()
        if (grants.any { it.ownedId == ownedId }) return

        grants.add(
            AppAccessGrant(
                id = UUID.randomUUID().toString(),
                ownedId = ownedId,
                rewardId = rewardId,
                title = title,
                packages = cleanPackages,
                remainingMillis = minutes.toLong() * 60_000L
            )
        )

        writeGrants(context, grants)
    }

    /** Активирует выбранные награды в переданном порядке. */
    @Synchronized
    fun activateGrants(
        context: Context,
        ownedIds: List<String>
    ): Set<String> {
        if (ownedIds.isEmpty()) return emptySet()

        val wanted = ownedIds.toSet()
        val grants = getGrants(context).toMutableList()
        val activated = mutableSetOf<String>()
        var orderOffset = 0L
        val now = System.currentTimeMillis()

        for (index in grants.indices) {
            val grant = grants[index]

            if (
                grant.ownedId in wanted &&
                grant.activatedAt == null &&
                grant.remainingMillis > 0L
            ) {
                grants[index] = grant.copy(activatedAt = now + orderOffset)
                orderOffset++
                activated += grant.ownedId
            }
        }

        if (activated.isNotEmpty()) {
            writeGrants(context, grants)
        }

        return activated
    }

    @Synchronized
    fun getGrantForOwnedId(
        context: Context,
        ownedId: String
    ): AppAccessGrant? {
        return getGrants(context).firstOrNull {
            it.ownedId == ownedId
        }
    }

    @Synchronized
    fun getRemainingMillisForPackage(
        context: Context,
        packageName: String
    ): Long {
        return getGrants(context)
            .asSequence()
            .filter {
                it.isActivated &&
                    packageName in it.packages &&
                    it.remainingMillis > 0L
            }
            .sumOf { it.remainingMillis }
    }

    /** Совместимость с текущей версией AccessibilityService. */
    @Synchronized
    fun getGroupForPackage(
        context: Context,
        packageName: String
    ): AppAccessGroup? {
        val first = orderedActiveGrants(
            getGrants(context),
            packageName
        ).firstOrNull() ?: return null

        return AppAccessGroup(
            id = first.value.id,
            packages = first.value.packages,
            remainingMillis = getRemainingMillisForPackage(
                context,
                packageName
            )
        )
    }

    /**
     * Списывает время по FIFO.
     * Если первая награда заканчивается посреди тика,
     * остаток этого тика переходит на следующую награду.
     *
     * Возвращает общую сумму оставшегося активированного времени
     * для указанного приложения.
     */
    @Synchronized
    fun consumeTime(
        context: Context,
        packageName: String,
        elapsedMillis: Long
    ): Long {
        val grants = getGrants(context).toMutableList()

        if (elapsedMillis <= 0L) {
            return grants.asSequence()
                .filter {
                    it.isActivated &&
                        packageName in it.packages &&
                        it.remainingMillis > 0L
                }
                .sumOf { it.remainingMillis }
        }

        var unspentElapsed = elapsedMillis
        val ordered = orderedActiveGrants(grants, packageName)

        for (entry in ordered) {
            if (unspentElapsed <= 0L) break

            val index = entry.index
            val grant = grants[index]
            val consumed = minOf(grant.remainingMillis, unspentElapsed)

            if (consumed <= 0L) continue

            grants[index] = grant.copy(
                remainingMillis = (grant.remainingMillis - consumed)
                    .coerceAtLeast(0L)
            )

            unspentElapsed -= consumed
        }

        if (ordered.isNotEmpty()) {
            writeGrants(context, grants)
        }

        return grants.asSequence()
            .filter {
                it.isActivated &&
                    packageName in it.packages &&
                    it.remainingMillis > 0L
            }
            .sumOf { it.remainingMillis }
    }

    private fun orderedActiveGrants(
        grants: List<AppAccessGrant>,
        packageName: String
    ): List<IndexedValue<AppAccessGrant>> {
        return grants.withIndex()
            .filter {
                it.value.isActivated &&
                    packageName in it.value.packages &&
                    it.value.remainingMillis > 0L
            }
            .sortedWith(
                compareBy<IndexedValue<AppAccessGrant>> {
                    it.value.activatedAt ?: Long.MAX_VALUE
                }.thenBy {
                    it.index
                }
            )
    }

    /**
     * Временная совместимость со старым путём покупки.
     * Будет заменена на addPendingGrant при обновлении MainActivity.
     */
    @Synchronized
    fun addTime(
        context: Context,
        packages: Set<String>,
        minutes: Int
    ) {
        val cleanPackages = packages.filter { it.isNotBlank() }.toSet()
        if (cleanPackages.isEmpty() || minutes <= 0) return

        val grants = getGrants(context).toMutableList()

        grants.add(
            AppAccessGrant(
                id = UUID.randomUUID().toString(),
                ownedId = "",
                rewardId = "",
                title = "Старый запас доступа",
                packages = cleanPackages,
                remainingMillis = minutes.toLong() * 60_000L,
                activatedAt = System.currentTimeMillis()
            )
        )

        writeGrants(context, grants)
    }
}
