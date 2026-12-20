import java.util.logging.Formatter;
import java.util.logging.LogRecord;
import java.io.PrintWriter;
import java.io.StringWriter;

public final class TlsPlaintextFormatter extends Formatter {
    @Override
    public String format(LogRecord record) {
        StringBuilder out = new StringBuilder();
        out.append(record.getInstant()).append(" | ")
           .append(record.getLevel()).append(" | ")
           .append(record.getLongThreadID()).append(" | ")
           .append(record.getLoggerName()).append(" | ")
           .append(formatMessage(record)).append(System.lineSeparator());

        // JSSE passes an already formatted dump as a parameter, without {0}.
        // SimpleFormatter consequently omits it.
        Object[] params = record.getParameters();
        if ("javax.net.ssl".equals(record.getLoggerName()) && params != null) {
            for (Object param : params) {
                out.append(String.valueOf(param)).append(System.lineSeparator());
            }
        }
        if (record.getThrown() != null) {
            StringWriter sw = new StringWriter();
            record.getThrown().printStackTrace(new PrintWriter(sw));
            out.append(sw);
        }
        return out.toString();
    }
}
