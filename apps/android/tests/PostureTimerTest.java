package ru.spinesmart.monitor;
public class PostureTimerTest {
  static void check(boolean condition, String name) { if (!condition) throw new AssertionError(name); }
  public static void main(String[] args) {
    PostureTimer t = new PostureTimer();
    for (int i=0;i<=10;i++) {
      boolean vibrated=t.sample(i*1000L,20,true,10,0,15);
      check(t.alert(i*1000L)==(i>=3),"three second alert " + i);
      check(vibrated==(i==10),"ten second vibration " + i);
    }
    check(!t.sample(11000,20,true,10,0,15),"only once per episode");
    t.sample(12000,0,true,10,0,15); check(!t.alert(12000),"upright cancels warning");
    t.sample(13000,20,true,2,0,15); t.sample(14000,20,true,2,0,15);
    check(t.sample(15000,20,true,2,0,15),"custom delay");
    t.sample(16000,Float.NaN,false,2,0,15); check(!t.alert(16000),"invalid data resets");
    t.sample(20000,20,true,2,0,15); check(!t.sample(26000,20,true,2,0,15),"data gap restarts timer");
    check(!t.alert(26000),"data gap does not trigger warning");
    t.reset();
    for (int i=0;i<5;i++) { check(!t.sample(i*1000,29,true,2,20,10),"inside upper limit"); check(!t.alert(i*1000),"no warning inside range"); }
    for (int i=5;i<=8;i++) t.sample(i*1000,30,true,10,20,10);
    check(t.alert(8000),"upper boundary triggers warning after 3s");
    t.sample(9000,20,true,10,20,10); check(!t.alert(9000),"return to chosen reference");
    for (int i=10;i<=13;i++) t.sample(i*1000,10,true,10,20,10);
    check(t.alert(13000),"lower boundary triggers warning");
    t.sample(14000,11,true,10,20,10); check(!t.alert(14000),"lower return clears warning");
    System.out.println("PostureTimer tests passed");
  }
}
