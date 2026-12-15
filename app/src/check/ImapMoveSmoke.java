import app.shixin.mail.*;
import com.sun.mail.iap.Argument;
import com.sun.mail.iap.Response;
import com.sun.mail.imap.protocol.*;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;

// Pure memory fixtures. No sockets, account or mail storage.
public final class ImapMoveSmoke {
    static class Fake extends IMAPProtocol {
        boolean deleted, utf8, supports = true;
        Fake() throws Exception {
            super(new ByteArrayInputStream("* OK mock\r\n".getBytes("US-ASCII")), new PrintStream(new ByteArrayOutputStream()), new Properties(), false);
        }
        public boolean hasCapability(String s) { return supports && s.equals("MOVE"); }
        public ListInfo[] list(String root,String pattern) {
            try {
                return new ListInfo[]{folder("\\Trash", "已删除"),folder("\\Archive", "历史邮件"),folder("\\Noselect", "父目录"),folder("", "项目/工作"),folder("", "INBOX")};
            }catch(Exception e){throw new AssertionError(e);}
        }
        private ListInfo folder(String attr,String name) throws Exception {
            return new ListInfo(new IMAPResponse("* LIST ("+attr+") \"/\" \""+(utf8 ? name : BASE64MailboxEncoder.encode(name))+"\"",utf8));
        }
        public Response[] command(String cmd,Argument args) {
            if(!cmd.equals("UID FETCH"))throw new AssertionError(cmd);
            try {return new Response[]{new FetchResponse(new IMAPResponse("* 4 FETCH (UID 17 FLAGS ("+(deleted?"\\Deleted":"\\Seen")+"))")),new Response("A1 OK done")};}
            catch(Exception e){throw new AssertionError(e);}
        }
    }
    static void rejects(Method method,Object... args)throws Exception {
        try { method.invoke(null,args);throw new AssertionError("expected refusal"); }
        catch(InvocationTargetException e){if(!(e.getCause() instanceof MoveProblem))throw e;}
    }
    public static void main(String[] args) {
        try { run(); } catch(Throwable failure) { failure.printStackTrace(System.out); System.exit(1); }
    }
    static void run()throws Exception {
        Class<?> c=Class.forName("app.shixin.mail.ImapMovesKt");
        Method folders=c.getDeclaredMethod("destinations",IMAPProtocol.class);folders.setAccessible(true);
        Method source=c.getDeclaredMethod("checkSource",IMAPProtocol.class,long.class);source.setAccessible(true);
        Method resolve=c.getDeclaredMethod("resolve",List.class,MoveTarget.class);resolve.setAccessible(true);
        Fake fake=new Fake();List<?> result=(List<?>)folders.invoke(null,fake);
        if(result.size()!=3 || !"已删除".equals(resolve.invoke(null,result,MovePlanKt.getTrashTarget())) || !"历史邮件".equals(resolve.invoke(null,result,MovePlanKt.getArchiveTarget())))throw new AssertionError(result);
        fake.utf8=true;
        if(!result.equals(folders.invoke(null,fake)))throw new AssertionError("UTF-8 mismatch");
        rejects(resolve,result,new MoveTarget(MoveKind.FOLDER,"不存在","不存在"));
        source.invoke(null,fake,17L); rejects(source,fake,18L);fake.deleted=true;rejects(source,fake,17L);
        fake.supports=false;rejects(folders,fake);
        System.out.println("IMAP fixtures passed: Unicode, folders, missing targets, UID, deleted flag, unsupported MOVE");
    }
}
