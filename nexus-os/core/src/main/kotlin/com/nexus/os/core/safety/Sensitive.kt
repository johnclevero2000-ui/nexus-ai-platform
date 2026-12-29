package com.nexus.os.core.safety

import com.nexus.os.core.agent.ScreenSnapshot
import com.nexus.os.core.util.fold

/** Oculta secretos en cualquier texto antes de mostrarlo a la IA, leerlo en voz alta o guardarlo. */
object Redactor {
    private val KEYS = Regex("\\b(?:ou|sk|pk|ghp|gho|ghs|github_pat|AKIA|xox[abp])[-_A-Za-z0-9]{12,}")
    private val LONG_DIGITS = Regex("(?<![\\d.,])\\d(?:[ -]?\\d){11,23}(?![\\d])")
    private val SECRET_FIELD = Regex("(?i)(contrase[nñ]a|password|clave|pin|cvv|cvc|token)(\\s*(?:es|is|:|=)\\s*)(\\S+)")
    private val CODE = Regex("(?<![\\d.,/:])(?:[A-Z]{1,3}-)?\\d(?:[ -]?\\d){3,7}(?![\\d/:]|[.,]\\d)")
    private val CODE_CONTEXT = Regex("\\b(codigo|code|otp|verificacion|verification|clave dinamica|token|2fa|autenticacion|un solo uso|one[- ]time)\\b")

    fun redact(text: String): String {
        if (text.isEmpty()) return text
        var s = KEYS.replace(text, "[clave oculta]")
        s = LONG_DIGITS.replace(s, "[número oculto]")
        s = SECRET_FIELD.replace(s) { it.groupValues[1] + it.groupValues[2] + "[oculto]" }
        if (CODE_CONTEXT.containsMatchIn(s.fold().replace('_', ' '))) s = CODE.replace(s, "[código oculto]")
        return s
    }

    fun hasSecret(text: String): Boolean = redact(text) != text
}

/** Reconoce aplicaciones y pantallas que nunca se leen, capturan ni controlan. */
class SensitiveDetector(private val userBlocked: Set<String> = emptySet()) {
    /** Motivo por el que la aplicación está protegida, o null. */
    fun blockedApp(packageName: String, label: String = ""): String? {
        if (packageName in userBlocked) return "la bloqueaste en Configuración"
        if (SYSTEM.any { packageName == it || packageName.endsWith(it) }) return "gestiona permisos e instalaciones del teléfono"
        val haystack = (packageName.replace('.', ' ').replace('_', ' ') + " " + label).fold()
        if (FINANCE.containsMatchIn(haystack)) return "es una aplicación financiera"
        if (SECRETS.containsMatchIn(haystack)) return "guarda contraseñas o códigos de verificación"
        return null
    }

    /** Motivo por el que la pantalla actual no se puede leer, o null. */
    fun blockedScreen(s: ScreenSnapshot): String? {
        blockedApp(s.packageName, s.appLabel)?.let { return "${s.appLabel} $it" }
        if (s.nodes.any { it.password }) return "hay un campo de contraseña en pantalla"
        val fields = s.nodes.filter { it.editable }
        if (fields.isNotEmpty() || s.fromOcr) {
            val text = s.nodes.joinToString(" ") { it.label + " " + it.hint }.fold()
            if (CARD.containsMatchIn(text)) return "la pantalla pide datos de una tarjeta"
            if (OTP.containsMatchIn(text)) return "la pantalla pide un código de verificación"
            if (s.fromOcr && PASSWORD.containsMatchIn(text)) return "la pantalla parece pedir una contraseña"
        }
        return null
    }

    companion object {
        private val SYSTEM = setOf(
            "com.google.android.packageinstaller", "com.android.packageinstaller", "com.google.android.permissioncontroller",
            "com.android.permissioncontroller", "com.android.systemui.auth", "com.samsung.android.biometrics.app.setting",
        )
        private val FINANCE = Regex(
            "\\b(bank|banks|banking|banco|banca|bancamovil|bcp|yape|yapeapp|plin|bbva|interbank|scotiabank|banbif|pichincha|tunki|izipay|" +
                "paypal|mercadopago|wallet|walletnfcrel|spay|samsungpay|binance|coinbase|metamask|trustwallet|nubank|wise|revolut|ligo|agora pay)\\b|bank|billetera",
        )
        private val SECRETS = Regex(
            "\\b(authenticator|authenticator2|bitwarden|1password|lastpass|dashlane|keepass\\w*|keepassdroid|authy|samsungpass|proton pass|vault)\\b|" +
                "gestor de contrasenas|password manager|carpeta segura",
        )
        private val CARD = Regex("\\b(numero de (?:la )?tarjeta|card number|cvv|cvc|codigo de seguridad de la tarjeta|fecha de vencimiento|expiry date|mm ?/ ?aa|mm ?/ ?yy)\\b")
        private val OTP = Regex(
            "\\b((?:ingresa|introduce|escribe|enter|digita)\\b.{0,40}\\b(?:codigo|code|token|otp)|codigo de verificacion|verification code|codigo sms|" +
                "clave dinamica|one[- ]time (?:code|password)|verificacion en (?:dos|2) pasos|2-step verification)\\b",
        )
        private val PASSWORD = Regex("\\b(contrasena|password|clave de internet|pin)\\b")
    }
}
