package app.aegis.vault

/**
 * Autosave is intentionally disabled by architectural design.
 *
 * Periodic COW commits every few seconds wear out flash storage and heat the device.
 * Explicit user save only.
 */
internal object Autosave {
    // Autosave disabled
}
