import app.shixin.mail.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;

// Run in a standalone ART process. Every HTTPS request must be a GET answered from memory.
public final class FolderSourceSmoke {
    static final Queue<String> replies = new ArrayDeque<>();
    static final List<String> requests = new ArrayList<>();
    static void check(boolean value) { if (!value) throw new AssertionError(requests.toString()); }
    static final class Fake extends HttpsURLConnection {
        Fake(URL url) { super(url); }
        public void connect() {} public void disconnect() {} public boolean usingProxy() { return false; }
        public String getCipherSuite() { return "fixture"; }
        public Certificate[] getLocalCertificates() { return null; }
        public Certificate[] getServerCertificates() { return null; }
        public long getContentLengthLong() { return -1; }
        public int getResponseCode() {
            check("gmail.googleapis.com".equals(url.getHost()) && "GET".equals(getRequestMethod()));
            requests.add(url.getFile());
            return 200;
        }
        public InputStream getInputStream() { return new ByteArrayInputStream(replies.remove().getBytes(StandardCharsets.UTF_8)); }
    }
    static FolderEntry entry(String name, String... flags) { return new FolderEntry(name, Arrays.asList(flags)); }
    static String path(MailTab tab, FolderEntry... entries) { return FolderSourceKt.resolveFolderPath(tab, Arrays.asList(entries)); }
    static void reject(Runnable action) {
        try { action.run(); throw new AssertionError("Expected MoveProblem"); }
        catch (Exception e) { if (!(e instanceof MoveProblem)) throw new AssertionError(e); }
    }
    public static void main(String[] args) {
        try { run(); } catch (Throwable failure) { failure.printStackTrace(System.out); System.exit(1); }
    }
    static void run() {
        check(path(MailTab.SENT, entry("Sent"), entry("已寄出", "\\Sent")).equals("已寄出"));
        check(path(MailTab.SPAM, entry("垃圾邮件"), entry("垃圾箱")).equals("垃圾邮件"));
        check(path(MailTab.DRAFTS, entry("草稿箱"), entry("Drafts", "\\NoSelect")).equals("草稿箱"));
        check(path(MailTab.TRASH, entry("Deleted Items")).equals("Deleted Items"));
        reject(() -> path(MailTab.TRASH, entry("工作/Trash"), entry("INBOX", "\\Trash")));
        reject(() -> path(MailTab.TRASH, entry("Trash"), entry("已删除")));
        reject(() -> path(MailTab.SPAM, entry("A", "\\Junk"), entry("B", "\\Junk")));
        reject(() -> path(MailTab.SPAM, entry("A", "\\Junk", "\\Trash")));
        URL.setURLStreamHandlerFactory(protocol -> new URLStreamHandler() {
            protected URLConnection openConnection(URL url) { check("https".equals(url.getProtocol())); return new Fake(url); }
        });
        GoogleMail api = new GoogleMail("fixture");
        Account owner = new Account(2, "a@example.org", false, 0L, Collections.emptyList(), true);
        Account replacement = new Account(2, "b@example.org", false, 0L, Collections.emptyList(), true);
        replies.add("{\"messages\":[{\"id\":\"m1\"}],\"nextPageToken\":\"a+b/1\"}");
        replies.add("{\"id\":\"m1\",\"labelIds\":[\"SENT\",\"STARRED\"],\"internalDate\":\"12345\",\"payload\":{\"headers\":[{\"name\":\"To\",\"value\":\"收件人 <b@example.org>\"},{\"name\":\"Subject\",\"value\":\"=?UTF-8?B?5L2g5aW9?=\"}]}}");
        FolderPage page = FolderSourceKt.googleFolderPage(api, owner, MailTab.SENT, 3, null);
        Letter mail = page.getItems().get(0).getMail();
        check(mail.getFrom().contains("收件人") && mail.getTitle().equals("你好") && mail.getSlot() == 2 && mail.getStar());
        check(mail.getBody() == null && mail.getHtml() == null && requests.size() == 2 && requests.get(1).contains("format=metadata"));
        reject(() -> FolderSourceKt.googleFolderPage(api, owner, MailTab.SPAM, 3, page.getNext()));
        reject(() -> FolderSourceKt.googleFolderPage(api, replacement, MailTab.SENT, 3, page.getNext()));
        replies.add("{}");
        check(FolderSourceKt.googleFolderPage(api, owner, MailTab.SENT, 3, page.getNext()).getNext() == null);
        check(requests.get(2).contains("pageToken=a%2Bb%2F1"));
        for (MailTab tab : Arrays.asList(MailTab.DRAFTS, MailTab.SPAM, MailTab.TRASH)) {
            replies.add("{}");
            FolderSourceKt.googleFolderPage(api, owner, tab, 3, null);
            String query = requests.get(requests.size()-1);
            check(query.contains("labelIds=" + (tab == MailTab.DRAFTS ? "DRAFT" : tab.name()) + "&"));
            check(query.contains("includeSpamTrash=true") == (tab != MailTab.DRAFTS));
        }
        String html = Base64.getUrlEncoder().encodeToString("<div>中文正文</div>".getBytes(StandardCharsets.UTF_8));
        replies.add("{\"id\":\"m1\",\"labelIds\":[\"SENT\"],\"payload\":{\"mimeType\":\"text/html\",\"body\":{\"data\":\""+html+"\"}}}");
        MailBody body = api.folderBody("m1", "SENT");
        check(body.getPlain().contains("中文正文") && body.getHtml().contains("中文正文"));
        replies.add("{\"id\":\"m1\",\"labelIds\":[\"SENT\",\"TRASH\"]}");
        reject(() -> api.folderBody("m1", "SENT"));
        check(replies.isEmpty() && requests.size() == 8);
        System.out.println("Folder fixtures passed on ART: roles, ambiguity, Gmail labels, paging, account isolation, recipient, lazy HTML");
    }
}
