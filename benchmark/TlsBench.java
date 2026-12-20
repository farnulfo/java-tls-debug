import javax.net.ssl.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.lang.management.*;
import java.util.Arrays;

public class TlsBench {
    static final int PORT = 18443;
    static final byte[] REQUEST = "GET /bench HTTP/1.1\r\nHost: localhost\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
    static final byte[] RESPONSE = ("HTTP/1.1 200 OK\r\nContent-Length: 1024\r\n\r\n" + "x".repeat(1024)).getBytes(StandardCharsets.US_ASCII);
    static final com.sun.management.ThreadMXBean THREAD = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    static final com.sun.management.OperatingSystemMXBean OS = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
    static long gcCount() { return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(x -> Math.max(0,x.getCollectionCount())).sum(); }
    static long gcMs() { return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(x -> Math.max(0,x.getCollectionTime())).sum(); }
    static void server() throws Exception {
        try (SSLServerSocket listener=(SSLServerSocket)SSLServerSocketFactory.getDefault().createServerSocket(PORT,50,InetAddress.getLoopbackAddress())) {
            listener.setEnabledProtocols(new String[]{"TLSv1.3"});
            System.out.println("READY");
            while(true) try(SSLSocket s=(SSLSocket)listener.accept()) {
                s.setTcpNoDelay(true);
                s.startHandshake();
                DataInputStream in=new DataInputStream(s.getInputStream());
                OutputStream out=s.getOutputStream();
                byte[] req=new byte[REQUEST.length];
                while(true) {
                    try { in.readFully(req); } catch(EOFException end) { break; }
                    out.write(RESPONSE); out.flush();
                }
            } catch(IOException e) { System.err.println(e); }
        }
    }
    static SSLSocket connect() throws Exception {
        SSLSocket s=(SSLSocket)SSLSocketFactory.getDefault().createSocket();
        s.setTcpNoDelay(true); s.setSoTimeout(10000);
        s.connect(new InetSocketAddress("localhost",PORT),10000);
        s.setEnabledProtocols(new String[]{"TLSv1.3"});
        SSLParameters p=s.getSSLParameters(); p.setEndpointIdentificationAlgorithm("HTTPS"); s.setSSLParameters(p);
        s.startHandshake();
        return s;
    }
    static void exchange(SSLSocket s, byte[] buf) throws Exception {
        OutputStream out=s.getOutputStream();
        out.write(REQUEST); out.flush();
        new DataInputStream(s.getInputStream()).readFully(buf);
        if (!Arrays.equals(buf,RESPONSE)) throw new IOException("Unexpected response");
    }
    static long percentile(long[] a,double p) { return a[(int)Math.ceil(p*a.length)-1]; }
    static void phase(String scenario, int n, boolean report, String mode, int run) throws Exception {
        boolean reuse=scenario.equals("persistent");
        byte[] buf=new byte[RESPONSE.length];
        long[] times=new long[n];
        SSLSocket persistent=reuse?connect():null;
        long alloc=THREAD.getCurrentThreadAllocatedBytes(), cpu=OS.getProcessCpuTime(), g=gcCount(), gm=gcMs(), t0=System.nanoTime();
        try {
            for(int i=0;i<n;i++) {
                long t=System.nanoTime();
                if(reuse) exchange(persistent,buf);
                else try(SSLSocket s=connect()) { exchange(s,buf); s.getSession().invalidate(); }
                times[i]=System.nanoTime()-t;
            }
        } finally { if(persistent!=null) persistent.close(); }
        long elapsed=System.nanoTime()-t0, cpuUsed=OS.getProcessCpuTime()-cpu, allocated=THREAD.getCurrentThreadAllocatedBytes()-alloc;
        if(report) {
            Arrays.sort(times);
            System.out.printf(java.util.Locale.ROOT,"%s,%s,%d,%d,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%d,%d%n",
                mode,scenario,run,n,n*1e9/elapsed,cpuUsed/1e3/n,allocated/(double)n,
                percentile(times,.50)/1e3,percentile(times,.95)/1e3,percentile(times,.99)/1e3,gcCount()-g,gcMs()-gm);
        }
    }
    public static void main(String[] args) throws Exception {
        if(args[0].equals("server")) {server();return;}
        THREAD.setThreadAllocatedMemoryEnabled(true);
        String mode=args[0]; int run=Integer.parseInt(args[1]);
        phase("persistent",Integer.getInteger("bench.persistent.warmup",2000),false,mode,run);
        phase("persistent",Integer.getInteger("bench.persistent.count",3000),true,mode,run);
        phase("new-connection",Integer.getInteger("bench.connection.warmup",80),false,mode,run);
        phase("new-connection",Integer.getInteger("bench.connection.count",120),true,mode,run);
    }
}
