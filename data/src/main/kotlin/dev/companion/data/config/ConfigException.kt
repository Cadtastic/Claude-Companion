package dev.companion.data.config

/** A configuration layer could not be parsed or the merged result is invalid. */
public class ConfigException(message: String, cause: Throwable? = null) : Exception(message, cause)
