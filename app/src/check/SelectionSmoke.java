import app.shixin.mail.*;
import java.util.*;
import static app.shixin.mail.InboxSelectionKt.*;

/** Exercise the packaged selection and gesture decisions on ART with synthetic rows. */
public final class SelectionSmoke {
    private static void verify(boolean result) { if(!result)throw new AssertionError(); }
    public static void main(String[] args) {
        try {
            Class.forName("app.shixin.mail.InboxGesturesKt");
            Class.forName("app.shixin.mail.BatchServerKt");
            Letter a = new Letter(47L,"first","a",0L,true,false,"text",0,null,"","");
            Letter b = new Letter(47L,"second","b",0L,false,true,"text",1,null,"","");
            Map<String,List<InboxRow>> groups = new LinkedHashMap<>();
            groups.put("今天",Collections.singletonList(new InboxRow(a,"")));
            groups.put("昨天",Collections.singletonList(new InboxRow(b,"")));
            Set<Long> ids = toggleMail(Collections.emptySet(),a.getIdentity());
            Set<Long> all = new HashSet<>(Arrays.asList(a.getIdentity(),b.getIdentity()));
            verify(selectedMail(groups,ids).equals(Collections.singletonList(a)));
            verify(selectedMail(groups,toggleGroup(ids,all)).equals(Arrays.asList(a,b)));
            verify(toggleGroup(all,all).isEmpty());
            groups.remove("今天");
            verify(selectedMail(groups,all).equals(Collections.singletonList(b)));
            verify(!afterBatch(a,BatchAction.READ).getUnread());
            verify(afterBatch(b,BatchAction.UNREAD).getStar());
            verify(afterBatch(a,BatchAction.STAR).getStar());
            verify(!afterBatch(b,BatchAction.UNSTAR).getStar());
            verify(afterBatch(a,BatchAction.TRASH)==null);
            verify(shouldReveal(-60,0,120));
            verify(!shouldReveal(-15,0,120));
            verify(shouldReveal(-18,-800,120));
            verify(!shouldReveal(-90,800,120));
            verify(trayOffset(-200,120)==-120 && trayOffset(-15+30,120)==0);
            for(int x=0;x<=240;x++) {
                verify(trayOffset(x,120)==0 && !shouldReveal(x,0,120));
                verify(!shouldReveal(x,800,120) && !shouldReveal(x,-800,120));
            }
            verify(readSwipeOffset(-20,120)==0 && readSwipeOffset(60,120)==60 && readSwipeOffset(300,120)==120);
            verify(shouldToggleRead(50,0,120) && shouldToggleRead(20,700,120));
            verify(!shouldToggleRead(20,0,120) && !shouldToggleRead(80,-700,120));
            verify(!shouldToggleRead(-50,700,120) && !shouldToggleRead(120,0,0));
            for(int x=-240;x<=0;x++) verify(!shouldToggleRead(x,0,120));
            System.out.println("ART selection, filters, batch flags, left reveal and right read-toggle decisions passed");
        } catch(Throwable t) {t.printStackTrace(System.out); System.exit(1);}
    }
}
