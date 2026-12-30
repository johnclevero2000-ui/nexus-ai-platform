package com.nexus.os.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Un proyecto encontrado. [externalId] es el identificador de la fuente: sobrevive a los cambios de nombre. */
@Entity(tableName = "radar_repositories", indices = [Index("source", "externalId", unique = true), Index("canonical"), Index("score"), Index("firstSeen"), Index("lastSeen")])
data class RadarRepository(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: String,
    val externalId: String,
    val canonical: String,
    val fullName: String,
    val owner: String,
    val name: String,
    val description: String,
    /** Traducción hecha en el teléfono. Vacía si no se activó. */
    val spanish: String = "",
    val url: String,
    val homepage: String,
    val language: String,
    val license: String,
    /** Separados por saltos de línea. */
    val topics: String,
    val stars: Int?,
    val forks: Int?,
    val createdAt: Long?,
    val pushedAt: Long?,
    val archived: Boolean,
    val fork: Boolean,
    val branch: String,
    val sizeKb: Int?,
    /** Nombres de categoría entre comas: «,AI,AGENT,». */
    val categories: String,
    /** Identificadores de radar entre comas. */
    val radars: String,
    /** Otras fuentes donde también apareció. */
    val alsoIn: String = "",
    /** Texto sin tildes para la búsqueda local. */
    val search: String,
    val score: Int,
    /** YES, PARTIAL, NO o UNKNOWN. */
    val compat: String,
    /** Parte de NEXUS que podría mejorar. Vacío si ninguna. */
    val nexusPart: String = "",
    /** Impulso de 0 a 1000. Null = datos insuficientes. */
    val momentum: Int? = null,
    /** Null = todavía no se miraron sus publicaciones. */
    val hasApk: Boolean? = null,
    val latestTag: String = "",
    val latestAt: Long? = null,
    /** Verdadero si se detectó recién creado; falso si ya existía y se descubrió ahora. */
    val isNew: Boolean,
    val firstSeen: Long,
    val lastSeen: Long,
)

/** Fuentes activables y fuentes RSS. */
@Entity(tableName = "radar_sources")
data class RadarSource(@PrimaryKey val key: String, val kind: String, val label: String, val url: String = "", val enabled: Boolean, val lastRun: Long = 0, val lastError: String = "", val found: Int = 0)

@Entity(tableName = "radar_filters")
data class RadarFilterRow(@PrimaryKey(autoGenerate = true) val id: Long = 0, val builtIn: String = "", val json: String, val enabled: Boolean = true, val position: Int = 0, val lastRun: Long = 0)

/** Desarrollador («USER») o proyecto («REPO») que se sigue. */
@Entity(tableName = "radar_subscriptions", indices = [Index("type", "target", unique = true), Index("repoId")])
data class RadarSubscription(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,
    val target: String,
    val repoId: Long? = null,
    val organization: Boolean = false,
    val commits: Boolean = false,
    val prereleases: Boolean = true,
    val createdAt: Long,
    val lastCheck: Long = 0,
    val lastEvent: Long = 0,
    val note: String = "",
)

@Entity(tableName = "radar_releases", foreignKeys = [ForeignKey(RadarRepository::class, ["id"], ["repoId"], onDelete = ForeignKey.CASCADE)], indices = [Index("repoId", "externalId", unique = true)])
data class RadarRelease(@PrimaryKey(autoGenerate = true) val id: Long = 0, val repoId: Long, val externalId: String, val tag: String, val name: String, val publishedAt: Long?, val prerelease: Boolean, val notes: String, val url: String, val seenAt: Long)

@Entity(tableName = "radar_assets", foreignKeys = [ForeignKey(RadarRelease::class, ["id"], ["releaseId"], onDelete = ForeignKey.CASCADE)], indices = [Index("releaseId", "externalId", unique = true)])
data class RadarAsset(@PrimaryKey(autoGenerate = true) val id: Long = 0, val releaseId: Long, val externalId: String, val name: String, val size: Long, val digest: String, val url: String, val apk: Boolean)

/** Medición real. El crecimiento sale solo de aquí. */
@Entity(tableName = "radar_snapshots", foreignKeys = [ForeignKey(RadarRepository::class, ["id"], ["repoId"], onDelete = ForeignKey.CASCADE)], indices = [Index("repoId", "at")])
data class RadarSnapshot(@PrimaryKey(autoGenerate = true) val id: Long = 0, val repoId: Long, val at: Long, val stars: Int, val forks: Int)

/** Novedades detectadas, avisadas o no. [key] impide repetirlas. */
@Entity(tableName = "radar_notifications", indices = [Index("key", unique = true), Index("at"), Index("repoId")])
data class RadarNotification(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val key: String, val type: String, val repoId: Long, val title: String, val score: Int, val at: Long,
    /** Cuándo ocurrió en la fuente. Con [at] da la latencia real. */
    val eventAt: Long?,
    /** «sola», «grupo», «callada» o «sin permiso». */
    val state: String, val followed: Boolean = false,
)

/** Marcas del usuario. Una fila protege al proyecto de la limpieza. */
@Entity(tableName = "radar_favorites", foreignKeys = [ForeignKey(RadarRepository::class, ["id"], ["repoId"], onDelete = ForeignKey.CASCADE)])
data class RadarFavorite(@PrimaryKey val repoId: Long, val favorite: Boolean = false, val later: Boolean = false, /** -1, 0 o 1. */ val interest: Int = 0, val muted: Boolean = false, val nexus: Boolean = false, val at: Long)

/** Ficha («FICHA») o análisis («RAPIDO», «COMPLETO», «CAMBIOS») de un proyecto en un commit concreto. */
@Entity(tableName = "radar_analyses", foreignKeys = [ForeignKey(RadarRepository::class, ["id"], ["repoId"], onDelete = ForeignKey.CASCADE)], indices = [Index("repoId", "kind", "version", unique = true)])
data class RadarAnalysis(@PrimaryKey(autoGenerate = true) val id: Long = 0, val repoId: Long, val kind: String, val version: String, val text: String, val model: String = "", val tokens: Int = 0, val costUsd: Double = 0.0, val at: Long)

/** Lo aprendido de las marcas: rasgo y peso. Se queda en el teléfono. */
@Entity(tableName = "radar_preferences")
data class RadarPreference(@PrimaryKey val trait: String, val weight: Double, val updatedAt: Long)

/** Marcas de tiempo por consulta, ETag y cuotas. */
@Entity(tableName = "radar_sync_state")
data class RadarSyncState(@PrimaryKey val key: String, val value: String, val at: Long)

/** Una consulta a internet: servicio, resultado y tiempo. */
@Entity(tableName = "radar_usage", indices = [Index("at")])
data class RadarUsage(@PrimaryKey(autoGenerate = true) val id: Long = 0, val at: Long, val service: String, val status: Int, val ms: Long)

/** Proyecto con sus marcas y lo que ganó. */
data class RadarRow(
    @androidx.room.Embedded val repo: RadarRepository,
    val favorite: Boolean?, val later: Boolean?, val interest: Int?, val muted: Boolean?, val nexus: Boolean?,
    val followed: Boolean,
)

data class ServiceUse(val service: String, val total: Int, val failed: Int, val ms: Long)
data class NewsCount(val type: String, val n: Int)

@Dao
interface RadarDao {
    // Proyectos
    @Insert suspend fun insert(r: RadarRepository): Long
    @Update suspend fun update(r: RadarRepository)
    @Query("SELECT * FROM radar_repositories WHERE id = :id") suspend fun repo(id: Long): RadarRepository?
    @Query("SELECT * FROM radar_repositories WHERE source = :source AND externalId = :externalId") suspend fun repo(source: String, externalId: String): RadarRepository?
    @Query("SELECT * FROM radar_repositories WHERE canonical = :canonical LIMIT 1") suspend fun byCanonical(canonical: String): RadarRepository?
    @Query("SELECT * FROM radar_repositories WHERE id IN (:ids)") suspend fun repos(ids: List<Long>): List<RadarRepository>
    @Query("SELECT COUNT(*) FROM radar_repositories") suspend fun repoCount(): Int
    @Query("UPDATE radar_repositories SET spanish = :text WHERE id = :id") suspend fun setSpanish(id: Long, text: String)

    @Query(ROWS + "WHERE r.id = :id") fun row(id: Long): Flow<RadarRow?>
    /** [q] vacío = todo. [cats]: comodín de categoría, por ejemplo «%,AI,%». */
    @Query(ROWS + "WHERE (:q = '' OR r.search LIKE '%' || :q || '%') AND (f.muted IS NULL OR f.muted = 0) AND r.categories LIKE :cats AND (:onlyNew = 0 OR r.isNew = 1) AND (:nexus = 0 OR r.nexusPart != '' OR f.nexus = 1) AND (:android = 0 OR r.compat = 'YES') ORDER BY CASE WHEN :newest = 1 THEN COALESCE(r.createdAt, r.firstSeen) ELSE r.score END DESC LIMIT 400")
    fun rows(q: String, cats: String, onlyNew: Boolean, nexus: Boolean, android: Boolean, newest: Boolean): Flow<List<RadarRow>>
    @Query(ROWS + "WHERE (f.muted IS NULL OR f.muted = 0) AND r.source = 'GITHUB' AND (:q = '' OR r.search LIKE '%' || :q || '%') AND r.stars >= 3 ORDER BY r.momentum IS NULL, r.momentum DESC, r.stars DESC LIMIT 200") fun trending(q: String): Flow<List<RadarRow>>
    @Query(ROWS + "WHERE (f.favorite = 1 OR f.later = 1 OR f.interest = 1 OR f.nexus = 1 OR (:muted = 1 AND (f.muted = 1 OR f.interest = -1))) AND (:q = '' OR r.search LIKE '%' || :q || '%') ORDER BY f.at DESC") fun marked(q: String, muted: Boolean): Flow<List<RadarRow>>
    @Query("SELECT * FROM radar_repositories WHERE (:q = '' OR search LIKE '%' || :q || '%') AND (:since = 0 OR COALESCE(createdAt, firstSeen) >= :since) AND (:nexus = 0 OR nexusPart != '') ORDER BY score DESC LIMIT :n") suspend fun best(q: String, since: Long, nexus: Boolean, n: Int): List<RadarRepository>
    @Query("SELECT COUNT(*) FROM radar_repositories WHERE firstSeen >= :since") fun foundSince(since: Long): Flow<Int>
    @Query("SELECT COUNT(*) FROM radar_repositories WHERE firstSeen >= :since AND score >= :score") fun goodSince(since: Long, score: Int): Flow<Int>
    /** Lo que merece medirse de nuevo: lo que guardas o sigues y lo que podría estar creciendo. */
    @Query("SELECT r.* FROM radar_repositories r LEFT JOIN radar_favorites f ON f.repoId = r.id WHERE r.source = 'GITHUB' AND r.lastSeen < :before AND (f.favorite = 1 OR f.later = 1 OR f.nexus = 1 OR EXISTS (SELECT 1 FROM radar_subscriptions s WHERE s.repoId = r.id) OR r.createdAt > :young OR r.momentum > 250) ORDER BY (f.repoId IS NOT NULL OR EXISTS (SELECT 1 FROM radar_subscriptions s WHERE s.repoId = r.id)) DESC, COALESCE(r.momentum, 0) + r.score DESC LIMIT :n")
    suspend fun toRefresh(before: Long, young: Long, n: Int): List<RadarRepository>
    @Query("SELECT * FROM radar_repositories WHERE source = 'GITHUB' AND hasApk IS NULL AND score >= :score AND firstSeen >= :since ORDER BY score DESC LIMIT :n") suspend fun toInspect(score: Int, since: Long, n: Int): List<RadarRepository>
    @Query("SELECT firstSeen - createdAt FROM radar_repositories WHERE isNew = 1 AND source = 'GITHUB' AND createdAt > :since ORDER BY firstSeen - createdAt") suspend fun delays(since: Long): List<Long>

    // Limpieza: nunca toca lo guardado ni lo seguido
    @Query("DELETE FROM radar_repositories WHERE lastSeen < :before AND $LOOSE") suspend fun prune(before: Long): Int
    @Query("DELETE FROM radar_repositories WHERE id IN (SELECT id FROM radar_repositories WHERE $LOOSE ORDER BY score DESC, lastSeen DESC LIMIT -1 OFFSET :keep)") suspend fun trim(keep: Int): Int
    @Query("DELETE FROM radar_snapshots WHERE at < :before") suspend fun pruneSnapshots(before: Long)
    /** Entre dos fechas deja una medición por periodo: la última. */
    @Query("DELETE FROM radar_snapshots WHERE at BETWEEN :from AND :to AND id NOT IN (SELECT MAX(id) FROM radar_snapshots GROUP BY repoId, at / :period)") suspend fun thinSnapshots(from: Long, to: Long, period: Long)
    @Query("DELETE FROM radar_notifications WHERE at < :before") suspend fun pruneNews(before: Long)
    @Query("DELETE FROM radar_usage WHERE at < :before") suspend fun pruneUsage(before: Long)
    @Query("DELETE FROM radar_sync_state WHERE at < :before AND `key` LIKE 'etag:%'") suspend fun pruneEtags(before: Long)

    // Mediciones, versiones y archivos
    @Insert suspend fun insert(s: RadarSnapshot): Long
    @Query("SELECT * FROM radar_snapshots WHERE repoId = :id ORDER BY at") suspend fun snapshots(id: Long): List<RadarSnapshot>
    @Query("SELECT * FROM radar_snapshots WHERE repoId = :id ORDER BY at") fun snapshotsFlow(id: Long): Flow<List<RadarSnapshot>>
    @Query("SELECT * FROM radar_snapshots WHERE at > :since ORDER BY at") fun recentSnapshots(since: Long): Flow<List<RadarSnapshot>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(r: RadarRelease): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(a: RadarAsset): Long
    @Query("SELECT * FROM radar_releases WHERE repoId = :id AND externalId = :externalId") suspend fun release(id: Long, externalId: String): RadarRelease?
    @Query("SELECT * FROM radar_releases WHERE repoId = :id ORDER BY publishedAt DESC") suspend fun releases(id: Long): List<RadarRelease>
    @Query("SELECT * FROM radar_releases WHERE repoId = :id ORDER BY publishedAt DESC") fun releasesFlow(id: Long): Flow<List<RadarRelease>>
    @Query("SELECT * FROM radar_assets WHERE releaseId IN (SELECT id FROM radar_releases WHERE repoId = :id)") suspend fun assets(id: Long): List<RadarAsset>
    @Query("SELECT * FROM radar_assets WHERE releaseId IN (SELECT id FROM radar_releases WHERE repoId = :id)") fun assetsFlow(id: Long): Flow<List<RadarAsset>>

    // Radares y fuentes
    @Insert suspend fun insert(f: RadarFilterRow): Long
    @Update suspend fun update(f: RadarFilterRow)
    @Query("SELECT * FROM radar_filters ORDER BY position, id") fun filters(): Flow<List<RadarFilterRow>>
    @Query("SELECT * FROM radar_filters ORDER BY position, id") suspend fun allFilters(): List<RadarFilterRow>
    @Query("UPDATE radar_filters SET lastRun = :at WHERE id = :id") suspend fun filterRan(id: Long, at: Long)
    @Query("DELETE FROM radar_filters WHERE id = :id AND builtIn = ''") suspend fun deleteFilter(id: Long)
    @Upsert suspend fun save(s: RadarSource)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addSource(s: RadarSource): Long
    @Query("SELECT * FROM radar_sources ORDER BY kind = 'RSS', `key`") fun sources(): Flow<List<RadarSource>>
    @Query("SELECT * FROM radar_sources ORDER BY kind = 'RSS', lastRun") suspend fun allSources(): List<RadarSource>
    @Query("UPDATE radar_sources SET lastRun = :at, lastError = :error, found = found + :found WHERE `key` = :key") suspend fun sourceRan(key: String, at: Long, error: String, found: Int)
    @Query("DELETE FROM radar_sources WHERE `key` = :key AND kind = 'RSS'") suspend fun deleteSource(key: String)

    // Seguimientos
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(s: RadarSubscription): Long
    @Update suspend fun update(s: RadarSubscription)
    @Query("SELECT * FROM radar_subscriptions ORDER BY type, target COLLATE NOCASE") fun subscriptions(): Flow<List<RadarSubscription>>
    @Query("SELECT * FROM radar_subscriptions ORDER BY lastCheck") suspend fun allSubscriptions(): List<RadarSubscription>
    @Query("SELECT * FROM radar_subscriptions WHERE id = :id") suspend fun subscription(id: Long): RadarSubscription?
    @Query("SELECT * FROM radar_subscriptions WHERE repoId = :id") suspend fun following(id: Long): RadarSubscription?
    @Query("DELETE FROM radar_subscriptions WHERE id = :id") suspend fun deleteSubscription(id: Long)
    @Query(ROWS + "WHERE EXISTS (SELECT 1 FROM radar_subscriptions s WHERE s.repoId = r.id) ORDER BY r.latestAt DESC") fun followedRows(): Flow<List<RadarRow>>

    // Marcas y aprendizaje
    @Upsert suspend fun save(f: RadarFavorite)
    @Query("SELECT * FROM radar_favorites WHERE repoId = :id") suspend fun mark(id: Long): RadarFavorite?
    @Query("SELECT * FROM radar_favorites") suspend fun allMarks(): List<RadarFavorite>
    @Query("DELETE FROM radar_favorites WHERE repoId = :id") suspend fun deleteMark(id: Long)
    @Upsert suspend fun save(p: RadarPreference)
    @Query("SELECT * FROM radar_preferences ORDER BY ABS(weight) DESC") suspend fun preferences(): List<RadarPreference>
    @Query("SELECT * FROM radar_preferences ORDER BY ABS(weight) DESC") fun preferencesFlow(): Flow<List<RadarPreference>>
    @Query("DELETE FROM radar_preferences") suspend fun forget()

    // Novedades
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(n: RadarNotification): Long
    @Query("SELECT `key` FROM radar_notifications WHERE `key` IN (:keys)") suspend fun known(keys: List<String>): List<String>
    @Query("SELECT COUNT(*) FROM radar_notifications WHERE state = 'sola' AND at >= :since") suspend fun soundedSince(since: Long): Int
    @Query("SELECT * FROM radar_notifications WHERE at >= :since ORDER BY id DESC LIMIT 1000") suspend fun newsSince(since: Long): List<RadarNotification>
    @Query("SELECT * FROM radar_notifications ORDER BY id DESC LIMIT 300") fun news(): Flow<List<RadarNotification>>
    @Query("SELECT type, COUNT(*) AS n FROM radar_notifications WHERE at >= :since GROUP BY type") fun newsCount(since: Long): Flow<List<NewsCount>>

    // Análisis
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(a: RadarAnalysis): Long
    @Query("SELECT * FROM radar_analyses WHERE repoId = :id ORDER BY id DESC") fun analyses(id: Long): Flow<List<RadarAnalysis>>
    @Query("SELECT * FROM radar_analyses WHERE repoId = :id AND kind = :kind ORDER BY id DESC LIMIT 1") suspend fun analysis(id: Long, kind: String): RadarAnalysis?
    @Query("SELECT * FROM radar_analyses WHERE kind != 'FICHA' ORDER BY id DESC LIMIT 100") fun allAnalyses(): Flow<List<RadarAnalysis>>

    // Estado y consumo
    @Upsert suspend fun save(s: RadarSyncState)
    @Query("SELECT * FROM radar_sync_state WHERE `key` = :key") suspend fun state(key: String): RadarSyncState?
    @Query("SELECT * FROM radar_sync_state WHERE `key` LIKE :like") suspend fun states(like: String): List<RadarSyncState>
    @Query("SELECT * FROM radar_sync_state WHERE `key` LIKE :like") fun statesFlow(like: String): Flow<List<RadarSyncState>>
    @Insert suspend fun insert(u: RadarUsage)
    @Query("SELECT service, COUNT(*) AS total, SUM(CASE WHEN status IN (200, 304) THEN 0 ELSE 1 END) AS failed, SUM(ms) AS ms FROM radar_usage WHERE at >= :since GROUP BY service ORDER BY total DESC") fun usage(since: Long): Flow<List<ServiceUse>>

    companion object {
        const val ROWS = "SELECT r.*, f.favorite, f.later, f.interest, f.muted, f.nexus, EXISTS (SELECT 1 FROM radar_subscriptions s WHERE s.repoId = r.id) AS followed FROM radar_repositories r LEFT JOIN radar_favorites f ON f.repoId = r.id "
        const val LOOSE = "id NOT IN (SELECT repoId FROM radar_favorites) AND id NOT IN (SELECT repoId FROM radar_subscriptions WHERE repoId IS NOT NULL) AND id NOT IN (SELECT repoId FROM radar_analyses WHERE kind != 'FICHA')"
    }
}
