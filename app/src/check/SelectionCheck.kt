package app.shixin.mail

fun main() {
    val a = Letter(5,"A","subject",0,true,false,"body",0)
    val b = a.copy(slot=1,unread=false,star=true)
    val c = a.copy(uid=6,title="other")
    val rows = listOf(a,b,c).map { InboxRow(it,"") }
    val group = linkedMapOf("今天" to rows.take(2),"昨天" to rows.takeLast(1))
    val first = setOf(a.identity,b.identity)
    val all = first + c.identity
    check(first.size==2)
    check(emptySet<Long>().toggleMail(a.identity).toggleMail(a.identity).isEmpty())
    check(setOf(a.identity).toggleGroup(first)==first)
    check(all.toggleGroup(first)==setOf(c.identity))
    check(selectedMail(group,all)==listOf(a,b,c))
    check(selectedMail(inboxGroups(rows,0,"subject"),all)==listOf(a,b))
    check(selectedMail(inboxGroups(rows,1,""),all)==listOf(a,c))
    check(selectedMail(inboxGroups(rows,2,""),all)==listOf(b))
    check(selectedMail(group,emptySet()).isEmpty())
    check(selectedMail(group,BatchResult(setOf(b.identity),"error").failed)==listOf(b))
    check(a.afterBatch(BatchAction.READ)==a.copy(unread=false))
    check(b.afterBatch(BatchAction.UNREAD)==b.copy(unread=true))
    check(a.afterBatch(BatchAction.STAR)==a.copy(star=true))
    check(b.afterBatch(BatchAction.UNSTAR)==b.copy(star=false))
    check(a.afterBatch(BatchAction.TRASH)==null)
    check(shouldReveal(-55f,0f,120f))
    check(!shouldReveal(-20f,0f,120f))
    check(shouldReveal(-20f,-680f,120f))
    check(!shouldReveal(-80f,680f,120f))
    check(!shouldReveal(-3f,-680f,120f))
    check(!shouldReveal(-120f,0f,0f))
    check(!shouldReveal(Float.NaN,-680f,120f))
    check(!shouldReveal(-120f,Float.NaN,120f))
    check(trayOffset(-400f,120f)==-120f)
    check(trayOffset(-40f+100f,120f)==0f)
    for (x in 0..240) {
        check(trayOffset(x.toFloat(),120f)==0f)
        for (speed in listOf(-2000f,0f,2000f))check(!shouldReveal(x.toFloat(),speed,120f))
    }
    println("Selection checks passed: scoped select all, day groups, account keys, flags, left swipe only and closing")
}
