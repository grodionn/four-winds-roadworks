package dev.fourwinds.roads;

/** Route the shared logging calls through Log4j on 1.16.5, which lacks SLF4J. */
public final class Logger {
    private final org.apache.logging.log4j.Logger log;

    Logger(String name) { log = org.apache.logging.log4j.LogManager.getLogger(name); }

    public void info(String message, Object... args) { log.info(message, args); }
    public void warn(String message, Object... args) { log.warn(message, args); }
    public void error(String message, Object... args) { log.error(message, args); }
}
