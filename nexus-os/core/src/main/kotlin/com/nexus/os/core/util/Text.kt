package com.nexus.os.core.util

import java.text.Normalizer

private val MARKS = Regex("\\p{Mn}+")
private val SPACES = Regex("\\s+")
private val WORD = Regex("[a-z0-9]+")

/** Minúsculas, sin tildes y con espacios simples. Base de toda comparación de texto en español. */
fun String.fold(): String =
    MARKS.replace(Normalizer.normalize(this, Normalizer.Form.NFD), "").lowercase().replace(SPACES, " ").trim()

fun String.words(): List<String> = WORD.findAll(fold()).map { it.value }.toList()

fun String.clip(max: Int): String = if (length <= max) this else take(max - 1).trimEnd() + "…"

/** Primera letra en minúscula, salvo en siglas: «IA», «APK». */
fun String.lower(): String = if (length > 1 && this[1].isUpperCase()) this else replaceFirstChar(Char::lowercase)
