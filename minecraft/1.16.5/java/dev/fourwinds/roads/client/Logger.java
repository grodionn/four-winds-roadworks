package dev.fourwinds.roads.client;

/**
 * Keep this adapter in the client package so it takes
 * precedence over the shared sources' wildcard SLF4J import.
 */
final class Logger {
    private final dev.fourwinds.roads.Logger log;

    Logger(String name) { log = dev.fourwinds.roads.LoggerFactory.getLogger(name); }

    void info(String message, Object... args) { log.info(message, args); }
    void warn(String message, Object... args) { log.warn(message, args); }
}
