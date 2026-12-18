package dev.companion.data.config

import dev.companion.domain.model.PanicSettings
import kotlinx.serialization.Serializable

/**
 * Policy for the panic and duress button (F17), from `config/panic.json`
 * (docs/configuration.md#panic-button, ADR-0023). Only policy lives here:
 * contacts, PINs and the message are entered and sealed on the device.
 */
@Serializable
public data class PanicLayer(
    val enabled: Boolean? = null,
    val triggerPresses: Int? = null,
    val triggerWindowMs: Long? = null,
    val countdownSeconds: Int? = null,
    val discreet: Boolean? = null,
    val updateIntervalSeconds: Int? = null,
    val maxDurationMinutes: Int? = null,
    val fixTimeoutMs: Long? = null,
    val retryDelayMs: Long? = null,
    val maxRetryDelayMs: Long? = null,
    val mapUrlTemplate: String? = null,
    val includeBattery: Boolean? = null,
    val maxContacts: Int? = null,
)

/** Field-by-field overlay: a value in [top] wins, a missing one falls through to [base]. */
internal fun overlayPanic(base: PanicLayer?, top: PanicLayer?): PanicLayer? {
    if (base == null || top == null) return top ?: base
    return PanicLayer(
        enabled = top.enabled ?: base.enabled,
        triggerPresses = top.triggerPresses ?: base.triggerPresses,
        triggerWindowMs = top.triggerWindowMs ?: base.triggerWindowMs,
        countdownSeconds = top.countdownSeconds ?: base.countdownSeconds,
        discreet = top.discreet ?: base.discreet,
        updateIntervalSeconds = top.updateIntervalSeconds ?: base.updateIntervalSeconds,
        maxDurationMinutes = top.maxDurationMinutes ?: base.maxDurationMinutes,
        fixTimeoutMs = top.fixTimeoutMs ?: base.fixTimeoutMs,
        retryDelayMs = top.retryDelayMs ?: base.retryDelayMs,
        maxRetryDelayMs = top.maxRetryDelayMs ?: base.maxRetryDelayMs,
        mapUrlTemplate = top.mapUrlTemplate ?: base.mapUrlTemplate,
        includeBattery = top.includeBattery ?: base.includeBattery,
        maxContacts = top.maxContacts ?: base.maxContacts,
    )
}

internal fun PanicLayer?.toPanicSettings(): PanicSettings {
    val layer = this ?: PanicLayer()
    val defaults = PanicSettings()
    return PanicSettings(
        enabled = layer.enabled ?: defaults.enabled,
        triggerPresses = layer.triggerPresses ?: defaults.triggerPresses,
        triggerWindowMs = layer.triggerWindowMs ?: defaults.triggerWindowMs,
        countdownSeconds = layer.countdownSeconds ?: defaults.countdownSeconds,
        discreet = layer.discreet ?: defaults.discreet,
        updateIntervalSeconds = layer.updateIntervalSeconds ?: defaults.updateIntervalSeconds,
        maxDurationMinutes = layer.maxDurationMinutes ?: defaults.maxDurationMinutes,
        fixTimeoutMs = layer.fixTimeoutMs ?: defaults.fixTimeoutMs,
        retryDelayMs = layer.retryDelayMs ?: defaults.retryDelayMs,
        maxRetryDelayMs = layer.maxRetryDelayMs ?: defaults.maxRetryDelayMs,
        // An empty template is allowed: it turns map links off.
        mapUrlTemplate = layer.mapUrlTemplate?.trim() ?: defaults.mapUrlTemplate,
        includeBattery = layer.includeBattery ?: defaults.includeBattery,
        maxContacts = layer.maxContacts ?: defaults.maxContacts,
    )
}
