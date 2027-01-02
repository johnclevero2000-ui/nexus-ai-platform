package com.nexus.os.core.hermes

import com.nexus.os.core.safety.InjectionGuard
import com.nexus.os.core.safety.Redactor

/** Una habilidad en el formato abierto Agent Skills: un SKILL.md con nombre, descripción y el procedimiento. */
data class SkillFile(val folder: String, val name: String, val description: String, val text: String) {
    companion object {
        const val EMPTY = "---\nname: mi-habilidad\ndescription: Qué hace y cuándo usarla\n---\n\n# Pasos\n\n1. \n\n# Cómo comprobar que salió bien\n\n- \n"

        fun read(folder: String, text: String): SkillFile { val head = head(text); return SkillFile(folder, head["name"]?.ifBlank { null } ?: folder.substringAfterLast('/'), head["description"].orEmpty(), text) }

        /** Lo que tiene que cumplir una habilidad que escribes o importas. Lanza el motivo si no vale. */
        fun check(text: String): SkillFile { fun no(why: String): Nothing = throw IllegalArgumentException(why)
            if (text.length > 60_000) no("La habilidad es demasiado larga"); if (!text.startsWith("---")) no("Falta la cabecera entre líneas «---», con name y description")
            val h = head(text); val name = h["name"].orEmpty(); if (!HermesSetup.NAME.matches(name)) no("El nombre solo puede llevar minúsculas, números y guiones"); if (h["description"].orEmpty().length !in 5..1_024) no("Falta una descripción que diga qué hace y cuándo usarla")
            if (text.substringAfter("---").substringAfter("\n---", "").isBlank()) no("Faltan los pasos"); if (Redactor.hasSecret(text)) no("Parece llevar una clave o un dato sensible. Quítalo"); if (InjectionGuard.clean(text).suspicious) no("Contiene una frase que intenta cambiar las reglas de la IA")
            return SkillFile("", name, h["description"].orEmpty(), text) }

        private fun head(t: String): Map<String, String> = t.removePrefix("---").substringBefore("\n---", "").lines().mapNotNull { l -> Regex("^(name|description):\\s*(.*)$").matchEntire(l.trimEnd())?.let { it.groupValues[1] to it.groupValues[2].trim().trim('"', '\'') } }.toMap()
    }
}
