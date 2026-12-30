package com.nexus.os.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Update
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

/** Un proyecto encontrado. [externalId] es el identificador de la fuente: sobrevive a los cambios de nombre. */
@Entity(tableName = "radar_repositories", indices = [Index("source", "externalId", unique = true), Index("canonical"), Index("score"), Index("firstSeen"), Index("lastSeen"), Index("about"), Index("createdAt")])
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
    // --- Desde la 0.6 ---
    /** Idioma original de la descripción, en dos letras. Vacío = sin mirar. */
    @ColumnInfo(defaultValue = "") val lang: String = "",
    /** Huella de la descripción, para reconocer las copiadas. Cero = sin descripción. */
    @ColumnInfo(defaultValue = "0") val about: Int = 0,
    /** Crecimiento medido, para ordenar. Null = datos insuficientes. Vale mientras [grownAt] sea reciente. */
    val gained: Int? = null, val speed: Double? = null, val percent: Double? = null, val accel: Double? = null,
    @ColumnInfo(defaultValue = "0") val sustained: Boolean = false,
    @ColumnInfo(defaultValue = "0") val grownAt: Long = 0,
    /** GREEN, YELLOW, RED o GRAY, y por qué. Vacío = sin calcular. */
    @ColumnInfo(defaultValue = "") val light: String = "",
    @ColumnInfo(defaultValue = "") val lightWhy: String = "",
    /** Cuándo se miraron sus publicaciones por última vez. */
    val releasesAt: Long? = null,
    /** Publicación más reciente con una APK. */
    val apkAt: Long? = null,
    /** Etiqueta de [ApkState]. */
    @ColumnInfo(defaultValue = "") val apkState: String = "",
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
data class RadarAsset(@PrimaryKey(autoGenerate = true) val id: Long = 0, val releaseId: Long, val externalId: String, val name: String, val size: Long, val digest: String, val url: String, val apk: Boolean,
    val downloads: Int? = null, /** Cuándo se subió el archivo. */ val createdAt: Long? = null, /** Cuándo lo vio NEXUS. Cero = antes de la 0.6. */ @ColumnInfo(defaultValue = "0") val seenAt: Long = 0)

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
    /** CRITICAL, HIGH, MEDIUM o LOW. */ @ColumnInfo(defaultValue = "MEDIUM") val level: String = "MEDIUM", /** Aviso especial, o vacío. */ @ColumnInfo(defaultValue = "") val special: String = "",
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

/** Lo propio de un modelo de Hugging Face. [files]: una línea por archivo. */
@Entity(tableName = "radar_models", foreignKeys = [ForeignKey(RadarRepository::class, ["id"], ["repoId"], onDelete = ForeignKey.CASCADE)], indices = [Index("family")])
data class RadarModel(
    @PrimaryKey val repoId: Long, val family: String, val lineage: String, val base: String, val params: Long?, val measured: Boolean, val architecture: String, val context: Int?, val modality: String, /** Entre comas. */ val formats: String, val downloads: Int?, val gated: Boolean,
    val files: String, /** Cuándo se consultaron los tamaños. Null = todavía no. */ val filesAt: Long? = null, /** Archivo que mejor encaja en este teléfono. */ val bestFile: String = "",
)

/** Lo leído de una APK sin descargarla entera. */
@Entity(tableName = "radar_apks", foreignKeys = [ForeignKey(RadarAsset::class, ["id"], ["assetId"], onDelete = ForeignKey.CASCADE)], indices = [Index("repoId")])
data class RadarApk(
    @PrimaryKey val assetId: Long, val repoId: Long, val packageName: String, val versionName: String, val versionCode: Long?, val minSdk: Int?, val targetSdk: Int?, /** Entre comas. */ val abis: String, val permissions: String, val signer: String, val signerName: String, val scheme: String, val size: Long, val files: Int, val read: Long, val at: Long,
)

/** Las listas de «Lo mejor para ti» de cada día. Sirven para no repetir siempre lo mismo. */
@Entity(tableName = "radar_top", primaryKeys = ["kind", "day", "position"], indices = [Index("repoId")])
data class RadarTop(val kind: String, /** Comienzo del día. */ val day: Long, val position: Int, val repoId: Long, val why: String)

/** Una APK encontrada, con su proyecto y su publicación. */
data class ApkRow(
    @androidx.room.Embedded val repo: RadarRepository, val assetId: Long, val file: String, val size: Long, val digest: String, val assetUrl: String, val downloads: Int?, val assetAt: Long?, val seenAt: Long, val tag: String, val publishedAt: Long?, val prerelease: Boolean, val releaseUrl: String,
    val favorite: Boolean?, val followed: Boolean, val minSdk: Int?, val abis: String?, val signer: String?, val signerName: String?, val scheme: String?,
) { /** Cuándo apareció de verdad la APK. */ val born get() = assetAt ?: publishedAt }
data class ModelRow(@androidx.room.Embedded val repo: RadarRepository, @androidx.room.Embedded(prefix = "m_") val model: RadarModel, val favorite: Boolean?, val followed: Boolean)
data class Shown(val repoId: Long, val n: Int)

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
    /** [folded]: la traducción sin tildes, para poder buscar también en español. */
    @Query("UPDATE radar_repositories SET spanish = :text, lang = :lang, search = search || ' ' || :folded WHERE id = :id") suspend fun setSpanish(id: Long, text: String, lang: String, folded: String)
    @Query("UPDATE radar_repositories SET light = :light, lightWhy = :why, score = :score WHERE id = :id") suspend fun setLight(id: Long, light: String, why: String, score: Int)
    @Query("SELECT id FROM radar_repositories WHERE spanish = '' AND description != '' AND source != 'HUGGING_FACE' AND id IN (:ids)") suspend fun untranslated(ids: List<Long>): List<Long>
    @Query("SELECT id FROM radar_repositories WHERE spanish = '' AND description != '' AND source != 'HUGGING_FACE' AND firstSeen >= :since ORDER BY score DESC LIMIT :n") suspend fun toTranslate(since: Long, n: Int): List<Long>
    @Query("SELECT COUNT(DISTINCT owner) FROM radar_repositories WHERE about = :about AND owner != :owner") suspend fun twins(about: Int, owner: String): Int
    @RawQuery(observedEntities = [RadarRepository::class, RadarFavorite::class, RadarSubscription::class]) fun list(q: SupportSQLiteQuery): Flow<List<RadarRow>>
    @RawQuery suspend fun listOnce(q: SupportSQLiteQuery): List<RadarRow>
    /** Lo que más opciones tiene de entrar en «Lo mejor para ti». */
    @Query("SELECT r.* FROM radar_repositories r LEFT JOIN radar_favorites f ON f.repoId = r.id WHERE COALESCE(f.muted, 0) = 0 AND COALESCE(f.interest, 0) >= 0 AND (r.firstSeen >= :since OR r.createdAt >= :since OR r.latestAt >= :since) ORDER BY r.score DESC LIMIT :n") suspend fun candidates(since: Long, n: Int): List<RadarRepository>
    @Query("SELECT COUNT(*) FROM radar_repositories WHERE createdAt >= :since") fun bornSince(since: Long): Flow<Int>
    @Query("SELECT COUNT(*) FROM radar_repositories WHERE createdAt >= :since AND (score >= :score OR momentum >= 350 OR sustained = 1)") fun emergingCount(since: Long, score: Int): Flow<Int>
    @Query("SELECT COUNT(*) FROM radar_repositories WHERE hasApk = 1") fun apkRepos(): Flow<Int>
    @Query("SELECT COUNT(*) FROM radar_repositories r JOIN radar_models m ON m.repoId = r.id WHERE r.firstSeen >= :since") fun modelsSince(since: Long): Flow<Int>
    @Query("SELECT COUNT(*) FROM radar_repositories WHERE grownAt >= :since AND (sustained = 1 OR gained >= 20)") fun trendCount(since: Long): Flow<Int>

    // Modelos
    @Upsert suspend fun save(m: RadarModel)
    @Query("SELECT * FROM radar_models WHERE repoId = :id") suspend fun model(id: Long): RadarModel?
    @Query("SELECT * FROM radar_models WHERE repoId = :id") fun modelFlow(id: Long): Flow<RadarModel?>
    @Query("SELECT * FROM radar_models WHERE repoId IN (:ids)") suspend fun models(ids: List<Long>): List<RadarModel>
    @Query(MODELS + "WHERE COALESCE(f.muted, 0) = 0 AND (:q = '' OR r.search LIKE '%' || :q || '%') ORDER BY COALESCE(r.createdAt, r.firstSeen) DESC LIMIT 1500") fun modelRows(q: String): Flow<List<ModelRow>>
    @Query("SELECT m.repoId FROM radar_models m JOIN radar_repositories r ON r.id = m.repoId WHERE m.filesAt IS NULL AND m.formats != '' AND m.repoId IN (:ids)") suspend fun unsized(ids: List<Long>): List<Long>
    @Query("SELECT m.repoId FROM radar_models m JOIN radar_repositories r ON r.id = m.repoId WHERE m.filesAt IS NULL AND (m.formats LIKE '%GGUF%' OR m.formats LIKE '%LiteRT%') AND (m.params IS NULL OR m.params < 9000000000) ORDER BY r.score DESC LIMIT :n") suspend fun toSize(n: Int): List<Long>

    // APK
    @Query(APKS + "WHERE a.apk = 1 AND COALESCE(f.muted, 0) = 0 AND (:q = '' OR r.search LIKE '%' || :q || '%') ORDER BY COALESCE(a.createdAt, v.publishedAt, a.seenAt) DESC LIMIT 400") fun apkRows(q: String): Flow<List<ApkRow>>
    /** APK publicadas de verdad después de [since] y vistas después de [since]. */
    @Query("SELECT COUNT(*) FROM radar_assets a JOIN radar_releases v ON v.id = a.releaseId WHERE a.apk = 1 AND a.seenAt >= :since AND COALESCE(a.createdAt, v.publishedAt, 0) >= :since") fun freshApks(since: Long): Flow<Int>
    @Query("SELECT COUNT(*) FROM radar_assets a JOIN radar_releases v ON v.id = a.releaseId WHERE a.apk = 1 AND a.seenAt >= :since AND COALESCE(a.createdAt, v.publishedAt, 0) < :since") fun oldApks(since: Long): Flow<Int>
    @Upsert suspend fun save(a: RadarApk)
    @Query("SELECT * FROM radar_apks WHERE repoId = :id ORDER BY at DESC") suspend fun apks(id: Long): List<RadarApk>
    @Query("SELECT * FROM radar_apks WHERE repoId = :id ORDER BY at DESC") fun apksFlow(id: Long): Flow<List<RadarApk>>
    /** Sin revisar todavía, o revisadas hace mucho y con interés. Primero lo que guardas y lo que habla de Android. */
    @Query("SELECT r.* FROM radar_repositories r LEFT JOIN radar_favorites f ON f.repoId = r.id WHERE r.source = 'GITHUB' AND COALESCE(f.muted, 0) = 0 AND (r.releasesAt IS NULL AND r.firstSeen >= :since AND (r.score >= :score OR r.categories LIKE '%,ANDROID,%' OR r.categories LIKE '%,KEYBOARD,%') OR r.releasesAt < :stale AND (f.favorite = 1 OR f.later = 1 OR r.categories LIKE '%,ANDROID,%' AND r.score >= :score)) ORDER BY (f.repoId IS NOT NULL) DESC, (r.releasesAt IS NULL) DESC, (r.search LIKE '%apk%') DESC, r.score DESC LIMIT :n")
    suspend fun toInspect(score: Int, since: Long, stale: Long, n: Int): List<RadarRepository>
    @Query("SELECT id FROM radar_repositories WHERE id IN (:ids) AND source = 'GITHUB' AND releasesAt IS NULL AND (categories LIKE '%,ANDROID,%' OR categories LIKE '%,KEYBOARD,%' OR search LIKE '%apk%') ORDER BY score DESC") suspend fun unchecked(ids: List<Long>): List<Long>

    // Lo mejor para ti
    @Query("DELETE FROM radar_top WHERE kind = :kind AND day = :day") suspend fun clearTop(kind: String, day: Long)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(t: List<RadarTop>)
    @Query("SELECT * FROM radar_top WHERE kind = :kind AND day = :day ORDER BY position") suspend fun top(kind: String, day: Long): List<RadarTop>
    @Query("SELECT repoId, COUNT(DISTINCT day) AS n FROM radar_top WHERE kind = :kind AND day < :day AND day >= :since GROUP BY repoId") suspend fun shown(kind: String, day: Long, since: Long): List<Shown>
    @Query("DELETE FROM radar_top WHERE day < :before") suspend fun pruneTop(before: Long)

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
    @Query("DELETE FROM radar_preferences WHERE trait = :trait") suspend fun deletePreference(trait: String)
    @Query("DELETE FROM radar_preferences") suspend fun forget()

    // Novedades
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(n: RadarNotification): Long
    @Query("SELECT * FROM radar_notifications WHERE `key` = :key") suspend fun noticed(key: String): RadarNotification?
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
        const val MODELS = "SELECT r.*, m.repoId AS m_repoId, m.family AS m_family, m.lineage AS m_lineage, m.base AS m_base, m.params AS m_params, m.measured AS m_measured, m.architecture AS m_architecture, m.context AS m_context, m.modality AS m_modality, m.formats AS m_formats, m.downloads AS m_downloads, m.gated AS m_gated, m.files AS m_files, m.filesAt AS m_filesAt, m.bestFile AS m_bestFile, f.favorite, EXISTS (SELECT 1 FROM radar_subscriptions s WHERE s.repoId = r.id) AS followed FROM radar_models m JOIN radar_repositories r ON r.id = m.repoId LEFT JOIN radar_favorites f ON f.repoId = r.id "
        const val APKS = "SELECT r.*, a.id AS assetId, a.name AS file, a.size AS size, a.digest AS digest, a.url AS assetUrl, a.downloads AS downloads, a.createdAt AS assetAt, a.seenAt AS seenAt, v.tag AS tag, v.publishedAt AS publishedAt, v.prerelease AS prerelease, v.url AS releaseUrl, f.favorite, EXISTS (SELECT 1 FROM radar_subscriptions s WHERE s.repoId = r.id) AS followed, x.minSdk AS minSdk, x.abis AS abis, x.signer AS signer, x.signerName AS signerName, x.scheme AS scheme FROM radar_assets a JOIN radar_releases v ON v.id = a.releaseId JOIN radar_repositories r ON r.id = v.repoId LEFT JOIN radar_favorites f ON f.repoId = r.id LEFT JOIN radar_apks x ON x.assetId = a.id "
        const val LOOSE = "id NOT IN (SELECT repoId FROM radar_favorites) AND id NOT IN (SELECT repoId FROM radar_subscriptions WHERE repoId IS NOT NULL) AND id NOT IN (SELECT repoId FROM radar_analyses WHERE kind != 'FICHA')"
    }
}

/** Orden de las listas. Los de crecimiento solo cuentan mediciones de los últimos dos días. */
enum class RadarSort(val label: String, internal val sql: String, val growth: Boolean = false) {
    SCORE("Relevancia", "r.score DESC, r.id DESC"), NEWEST("Recién publicados", "COALESCE(r.createdAt, r.firstSeen) DESC"), EMERGING("Emergentes", "(r.sustained = 1) DESC, COALESCE(r.momentum, 0) + r.score * 6 DESC"), ABSOLUTE("Más estrellas ganadas", "r.gained IS NULL, r.gained DESC, r.score DESC", true), PERCENT("Mayor porcentaje", "r.percent IS NULL, r.percent DESC, r.score DESC", true),
    SPEED("Mayor velocidad", "r.speed IS NULL, r.speed DESC, r.score DESC", true), ACCEL("Mayor aceleración", "r.accel IS NULL, r.accel DESC, r.score DESC", true), STARS("Más estrellas", "r.stars IS NULL, r.stars DESC"), UPDATED("Actualizados", "r.pushedAt IS NULL, r.pushedAt DESC"),
}

/** Consulta de una lista. Los textos viajan siempre como parámetros, nunca dentro de la orden. */
data class RadarList(
    val q: List<String> = emptyList(), val category: String = "", val source: String = "", val light: String = "", val language: String = "", val radar: Long = 0, val apk: Boolean = false, val licensed: Boolean = false, val minScore: Int = 0, val nexus: Boolean = false, val android: Boolean = false, val minStars: Int = 0,
    /** Creado después de esta fecha. */ val bornAfter: Long = 0, val seenAfter: Long = 0, val measuredAfter: Long = 0, val sort: RadarSort = RadarSort.SCORE, val limit: Int = 300,
) {
    fun sql(): SupportSQLiteQuery {
        val where = mutableListOf("COALESCE(f.muted, 0) = 0"); val args = mutableListOf<Any>()
        fun add(c: String, vararg a: Any) { where += c; args.addAll(a) }
        q.filter { it.isNotBlank() }.take(6).forEach { add("r.search LIKE ? ESCAPE '\\'", "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%") }
        if (category.isNotEmpty()) add("r.categories LIKE ?", "%,$category,%"); if (source.isNotEmpty()) add("(r.source = ? OR r.alsoIn LIKE ?)", source, "%$source%"); if (light.isNotEmpty()) add("r.light = ?", light); if (language.isNotEmpty()) add("r.language = ?", language)
        if (radar != 0L) add("r.radars LIKE ?", "%,$radar,%"); if (apk) add("r.hasApk = 1"); if (licensed) add("r.license NOT IN ('', 'NOASSERTION')"); if (minScore > 0) add("r.score >= ?", minScore); if (nexus) add("(r.nexusPart != '' OR f.nexus = 1)"); if (android) add("(r.categories LIKE '%,ANDROID,%' OR r.categories LIKE '%,KEYBOARD,%' OR r.hasApk = 1 OR r.source = 'FDROID')")
        if (minStars > 0) add("r.stars >= ?", minStars); if (bornAfter > 0) add("r.createdAt >= ?", bornAfter); if (seenAfter > 0) add("r.firstSeen >= ?", seenAfter); if (measuredAfter > 0) add("r.grownAt >= ?", measuredAfter)
        return androidx.sqlite.db.SimpleSQLiteQuery(RadarDao.ROWS + "WHERE " + where.joinToString(" AND ") + " ORDER BY ${sort.sql} LIMIT ${limit.coerceIn(1, 5_000)}", args.toTypedArray())
    }
}
