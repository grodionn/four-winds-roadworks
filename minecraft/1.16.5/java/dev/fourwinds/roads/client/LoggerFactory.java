package dev.fourwinds.roads.client;

final class LoggerFactory {
    private LoggerFactory() {}

    static Logger getLogger(String name) { return new Logger(name); }
}
