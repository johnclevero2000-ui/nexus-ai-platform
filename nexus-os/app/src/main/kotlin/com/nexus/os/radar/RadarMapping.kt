package com.nexus.os.radar

import com.nexus.os.core.radar.Asset
import com.nexus.os.core.radar.Brief
import com.nexus.os.core.radar.Category
import com.nexus.os.core.radar.Classifier
import com.nexus.os.core.radar.Compatibility
import com.nexus.os.core.radar.FilterCodec
import com.nexus.os.core.radar.Project
import com.nexus.os.core.radar.RadarFilter
import com.nexus.os.core.radar.Release
import com.nexus.os.core.radar.Snapshot
import com.nexus.os.core.radar.SourceId
import com.nexus.os.data.RadarAsset
import com.nexus.os.data.RadarFilterRow
import com.nexus.os.data.RadarRelease
import com.nexus.os.data.RadarRepository
import com.nexus.os.data.RadarSnapshot

val RadarRepository.sourceId get() = SourceId.valueOf(source)
val RadarRepository.categoryList: List<Category> get() = categories.split(',').mapNotNull { n -> Category.entries.firstOrNull { it.name == n } }
fun RadarRepository.project() = Project(sourceId, externalId, fullName, owner, name, description, url, homepage, language, license, topics.split('\n').filter { it.isNotEmpty() }, stars, forks, createdAt, pushedAt, archived, fork, branch, sizeKb)
fun RadarRepository.latency(): Long? = createdAt?.takeIf { isNew }?.let { firstSeen - it }

/** Datos de la fuente sobre la fila existente, si la hay. Lo que la fuente dejó de decir no borra lo que ya se sabía. */
fun Project.row(old: RadarRepository?, now: Long): RadarRepository {
    val cats = ",${Classifier.of(this).joinToString(",") { it.name }},"
    val search = "$text ${fullName.lowercase()} ${language.lowercase()}"
    return if (old == null) RadarRepository(
        source = source.name, externalId = externalId, canonical = canonical, fullName = fullName, owner = owner, name = name, description = description, url = url, homepage = homepage, language = language, license = license, topics = topics.joinToString("\n"),
        stars = stars, forks = forks, createdAt = createdAt, pushedAt = pushedAt, archived = archived, fork = fork, branch = branch, sizeKb = sizeKb, categories = cats, radars = ",", search = search, score = 0, compat = Compatibility.of(this).level.name,
        nexusPart = Brief.part(this).orEmpty(), isNew = createdAt != null && now - createdAt!! < NEW_FOR, firstSeen = now, lastSeen = now,
    ) else old.copy(
        canonical = canonical, fullName = fullName, owner = owner, name = name, description = description.ifEmpty { old.description }, spanish = if (description.isNotEmpty() && description != old.description) "" else old.spanish, url = url, homepage = homepage.ifEmpty { old.homepage }, language = language.ifEmpty { old.language },
        license = license.ifEmpty { old.license }, topics = if (topics.isEmpty()) old.topics else topics.joinToString("\n"), stars = stars ?: old.stars, forks = forks ?: old.forks, createdAt = old.createdAt ?: createdAt, pushedAt = pushedAt ?: old.pushedAt, archived = archived, branch = branch.ifEmpty { old.branch }, sizeKb = sizeKb ?: old.sizeKb,
        categories = cats, search = search, nexusPart = Brief.part(this).orEmpty(), lastSeen = now,
    )
}
/** Hasta cuándo se considera «recién publicado». */
const val NEW_FOR = 14 * 86_400_000L

fun RadarSnapshot.point() = Snapshot(at, stars, forks)
fun RadarRelease.release(assets: List<RadarAsset>) = Release(externalId, tag, name, publishedAt, prerelease, notes, url, assets.filter { it.releaseId == id }.map { Asset(it.externalId, it.name, it.size, it.digest, it.url) })
fun RadarFilterRow.filter(): RadarFilter? = FilterCodec.decode(json, id, enabled, builtIn)
