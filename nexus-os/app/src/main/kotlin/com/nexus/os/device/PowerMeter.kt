package com.nexus.os.device

import android.content.Context
import android.os.BatteryManager
import android.os.PowerManager

/** Consumo medido con el contador de carga de la batería. Incluye todo el teléfono, no solo NEXUS: Android no da el dato por app. */
class PowerMeter(context: Context) {
    private val battery = context.getSystemService(BatteryManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val packageName = context.packageName

    /** Carga restante en mAh, o null si el teléfono no la informa. */
    fun chargeMah(): Double? = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER).takeIf { it > 0 }?.let { it / 1000.0 }
    fun percent(): Int = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    fun charging(): Boolean = battery.isCharging
    fun usedSince(before: Double?): Double? = chargeMah()?.let { now -> before?.minus(now) }?.takeIf { it >= 0 && !charging() }
    fun unrestricted(): Boolean = power.isIgnoringBatteryOptimizations(packageName)
    fun systemSaver(): Boolean = power.isPowerSaveMode
}
