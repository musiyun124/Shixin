import app.shixin.mail.*;
import java.util.*;


/** Check packaged tab IDs, layout and contacts initialization on ART. */
public final class MailTabsSmoke {
    private static void check(boolean ok) { if(!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        try {
            Class.forName("app.shixin.mail.MailTabsUiKt");
            Class.forName("app.shixin.mail.FolderViewKt");
            List<MailTab> defaults=Arrays.asList(MailTab.values());
            check(defaults.equals(Arrays.asList(MailTab.values())) && defaults.size()==7);
            check(MailTab.TRASH.getTitle().equals("回收站") && MailTab.SPAM.getTitle().equals("垃圾箱"));
            check(MailTab.SENT.getTitle().equals("已发送"));
            Class.forName("com.itos.coui.menu.MenuKt");
            List<MailTab> more=Arrays.asList(MailTab.SENT,MailTab.DRAFTS,MailTab.TRASH,MailTab.SPAM);
            MailTabLayout initial=new MailTabLayout(MailTab.ALL);
            check(initial.getButtonLabel().equals("更多"));
            check(initial.getOverflow().equals(more) && initial.getMenuSelection()==null);
            for(MailTab tab:defaults) {
                MailTabLayout picked = new MailTabLayout(tab);
                boolean inMenu=more.contains(tab);
                check((picked.getMenuSelection()==tab)==inMenu);
                check(picked.getButtonLabel().equals(inMenu?tab.getTitle():"更多"));
            }
            Class.forName("app.shixin.mail.ContactsUiKt");
            check(SettingsPage.MAILBOXES.getTitle().equals("我的邮箱"));
            check(SettingsPage.ROOT.getTitle()==null);
            Letter msg=new Letter(3L,"Alice <a@example.org>","hi",10L,true,false,"",0,null,"other@example.org","");
            Account a=new Account(0,"owner@example.org",false,0L,Arrays.asList(msg,msg),false);
            List<MailContact> contacts=MailContactsKt.recentContacts(Collections.singletonList(a),-1);
            check(contacts.size()==1 && contacts.get(0).getAddress().equals("a@example.org"));
            check(MailContactsKt.filterContacts(contacts,"ALICE").size()==1);
            check(MailContactsKt.recentContacts(Collections.singletonList(a),1).isEmpty());
            System.out.println("ART: filter strip layout, fixed more order, COUI menu and recent contacts OK");
        } catch(Throwable error) { error.printStackTrace(System.out);System.exit(1); }
    }
}
