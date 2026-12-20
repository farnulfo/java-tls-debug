import com.sun.tools.attach.VirtualMachine;
import java.util.logging.Level;
import javax.management.MBeanServerConnection;
import javax.management.ObjectName;
import javax.management.remote.JMXConnector;
import javax.management.remote.JMXConnectorFactory;
import javax.management.remote.JMXServiceURL;

public class TlsLogLevel {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            System.err.println("Usage : java TlsLogLevel.java <PID> <ALL|OFF|FINE|...>");
            System.exit(2);
        }
        String level = Level.parse(args[1]).getName();
        String address;
        VirtualMachine vm = VirtualMachine.attach(args[0]);
        try {
            address = vm.getAgentProperties().getProperty("com.sun.management.jmxremote.localConnectorAddress");
            if (address == null) address = vm.startLocalManagementAgent();
        } finally {
            vm.detach();
        }
        try (JMXConnector connector = JMXConnectorFactory.connect(new JMXServiceURL(address))) {
            MBeanServerConnection server = connector.getMBeanServerConnection();
            ObjectName name = new ObjectName("java.util.logging:type=Logging");
            String logger = "javax.net.ssl";
            String[] signature = {"java.lang.String"};
            Object before = server.invoke(name, "getLoggerLevel", new Object[]{logger}, signature);
            if (before == null) throw new IllegalStateException("Logger absent : effectue d'abord un appel HTTPS.");
            server.invoke(name, "setLoggerLevel", new Object[]{logger, level},
                    new String[]{"java.lang.String", "java.lang.String"});
            Object after = server.invoke(name, "getLoggerLevel", new Object[]{logger}, signature);
            System.out.println(logger + " : " + before + " -> " + after);
        }
    }
}
