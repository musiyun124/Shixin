import app.shixin.mail.*;
import java.util.*;

/** Packaged inbox scope UI and menu helpers, using synthetic accounts only. */
public final class ScopeSmoke {
    private static void verify(boolean ok) { if(!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        try {
            Class.forName("app.shixin.mail.MailTabsUiKt");
            Class.forName("com.itos.coui.menu.MenuKt");
            Account one = new Account(0,"one@example.invalid",false,0L,Collections.emptyList(),false);
            Account two = new Account(2,"two@example.invalid",false,0L,Collections.emptyList(),true);
            List<Account> accounts = Arrays.asList(one,two);
            verify(AccountFlowKt.ALL_MAILBOXES.equals("全部邮箱"));
            verify(AccountFlowKt.mailboxScopeName(accounts,-1).equals("全部邮箱"));
            verify(AccountFlowKt.mailboxScopeName(accounts,2).equals(two.getAddress()));
            verify(AccountFlowKt.validMailboxScope(accounts,9)==-1);
            verify(AccountFlowKt.mailboxScopeChoices(Collections.singletonList(one),0).isEmpty());
            verify(AccountFlowKt.mailboxScopeChoices(accounts,-1).equals(Arrays.asList(-1,0,2)));
            verify(AccountFlowKt.mailboxScopeChoices(accounts,2).equals(Arrays.asList(-1,2,0)));
            verify(AccountFlowKt.compactMailboxLabel("short@example.com",18).equals("short@example.com"));
            verify(AccountFlowKt.compactMailboxLabel("very.long.mailbox.name@example.com",18).equals("very.…@example.com"));
            verify(AccountFlowKt.compactMailboxLabel("a.very.long.mailbox.name@example.org",18).equals("a.ver…@example.org"));
            verify(AccountFlowKt.compactMailboxLabel("longlocalpartonly",18).equals("longlocalpartonly"));
            verify(AccountFlowKt.compactMailboxLabel("1234567890abcdefghij",18).equals("1234567890abcdefg…"));
            verify(AccountFlowKt.compactMailboxLabel("abcdefgh@averyveryverylong.example",18).equals("abcdefgh@averyver…"));
            Account third = new Account(3,"a.very.long.mailbox.name@example.org",false,0L,Collections.emptyList(),false);
            verify(AccountFlowKt.mailboxScopeLabel(Arrays.asList(third),3).equals("a.v…@example.org"));
            verify(AccountFlowKt.scopeTabLabel(Collections.singletonList(one),0).equals("全部邮箱"));
            verify(AccountFlowKt.scopeTabLabel(accounts,-1).equals("全部邮箱"));
            verify(AccountFlowKt.scopeTabLabel(accounts,2).equals(AccountFlowKt.compactMailboxLabel(two.getAddress(),16)));
            System.out.println("ART: scope tab labels, single/no menu, account ordering and stale fallback OK");
        } catch(Throwable error) { error.printStackTrace(System.out);System.exit(1); }
    }
}
