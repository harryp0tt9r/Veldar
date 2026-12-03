package dev.veldar.test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;

/**
 * Collects the lines the server logs while it is open, formatted as the log shows them (the mod's [Veldar] lines are log lines,
 * and the tests of the 0.2 game's measuring read them). Close it in the same step: it is a listener on the root logger.
 */
final class LogCapture implements AutoCloseable {
	private static int counter;

	private final List<String> lines = new CopyOnWriteArrayList<>();
	private final LoggerContext context = (LoggerContext) LogManager.getContext(false);
	private final AbstractAppender appender;

	LogCapture() {
		String name = "veldar-test-capture-" + counter++;
		appender = new AbstractAppender(name, null, null, true, Property.EMPTY_ARRAY) {
			@Override
			public void append(LogEvent event) {
				lines.add(event.getMessage().getFormattedMessage());
			}
		};
		appender.start();
		context.getConfiguration().getRootLogger().addAppender(appender, Level.INFO, null);
		context.updateLoggers();
	}

	/** The captured lines that contain this text. */
	List<String> with(String text) {
		return lines.stream().filter(line -> line.contains(text)).toList();
	}

	@Override
	public void close() {
		context.getConfiguration().getRootLogger().removeAppender(appender.getName());
		appender.stop();
		context.updateLoggers();
	}
}
