import app.shixin.mail.*;
import java.io.*;
import java.net.*;
import java.security.cert.Certificate;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import java.nio.charset.StandardCharsets;

// Runs in a separate ART process. All requests are answered from memory.
public final class MoveSmoke {
    static final Queue<String> replies = new ArrayDeque<>();
    static final List<String> requests = new ArrayList<>();
    static final String inbox = "{\"id\":\"m1\",\"labelIds\":[\"INBOX\",\"STARRED\"]}";
    static final String labels = "{\"labels\":[{\"type\":\"system\",\"id\":\"INBOX\",\"name\":\"Inbox\"},{\"type\":\"user\",\"id\":\"Label_7\",\"name\":\"工作\"}]}";
    static void check(boolean v) { if (!v) throw new AssertionError(requests.toString()); }
    static final class Fake extends HttpsURLConnection {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        Fake(URL u){ super(u); }
        public void connect(){} public void disconnect(){} public boolean usingProxy(){return false;}
        public String getCipherSuite(){return "fixture";}
        public Certificate[] getLocalCertificates(){return null;}
        public Certificate[] getServerCertificates(){return null;}
        public long getContentLengthLong(){return -1;}
        public OutputStream getOutputStream(){return out;}
        public int getResponseCode(){
            check(url.getHost().equals("gmail.googleapis.com"));
            requests.add(getRequestMethod()+" "+url.getPath()+" "+new String(out.toByteArray(),StandardCharsets.UTF_8));
            if ("denied".equals(replies.peek())) {replies.remove();return 403;}
            return 200;
        }
        public InputStream getInputStream(){return new ByteArrayInputStream(replies.remove().getBytes(StandardCharsets.UTF_8));}
    }
    public static void main(String[] args) throws Exception {
        URL.setURLStreamHandlerFactory(protocol -> new URLStreamHandler(){
            protected URLConnection openConnection(URL url){check("https".equals(url.getProtocol()));return new Fake(url);}
        });
        GoogleMail api = new GoogleMail("fixture");
        MoveTarget archive=MovePlanKt.getArchiveTarget(),trash=MovePlanKt.getTrashTarget();
        replies.add(inbox);replies.add("{\"id\":\"m1\",\"labelIds\":[\"STARRED\"]}");
        api.move("m1",archive);
        check(requests.get(1).contains("/m1/modify ") && requests.get(1).contains("\"removeLabelIds\":[\"INBOX\"]"));
        replies.add(inbox);replies.add("{\"id\":\"m1\",\"labelIds\":[\"TRASH\"]}");api.move("m1",trash);
        check(requests.get(3).endsWith("/m1/trash "));
        replies.add(labels);List<MoveTarget> dest=api.destinations();check(dest.size()==1);
        replies.add(labels);replies.add(inbox);replies.add("{\"id\":\"m1\",\"labelIds\":[\"Label_7\"]}");
        api.move("m1",dest.get(0));check(requests.get(7).contains("\"addLabelIds\":[\"Label_7\"]"));
        replies.add(inbox);api.setFlags("m1",false,null);check(!requests.get(8).contains("STARRED") && requests.get(8).contains("UNREAD"));
        replies.add(inbox);replies.add(inbox);
        try {api.move("m1",archive);throw new AssertionError();}catch(Exception e){check(e instanceof MoveProblem);}
        replies.add("denied");try {api.move("m1",trash);throw new AssertionError();}catch(Exception e){check(e instanceof NeedsConsent);}
        check(replies.isEmpty() && requests.size()==12);
        for(String req:requests)check(!req.startsWith("DELETE"));
        Class.forName("app.shixin.mail.ImapMovesKt");Class.forName("app.shixin.mail.MoveDialogsKt");
        System.out.println("ART Gmail fixture passed: archive, trash, user label, flags, unconfirmed and 403");
    }
}
