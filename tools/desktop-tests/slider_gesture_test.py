#!/usr/bin/env python3
"""10.2 desktop test of Ui.VSlider.swipeTouch (Graphic EQ BANDS row).

It cuts the real code out of Ui.java (so it can never drift from the app), compiles it against tiny stubs of
MotionEvent / ViewConfiguration / the parent view, and replays touch sequences. Needs only a JDK.
usage: python3 tools/desktop-tests/slider_gesture_test.py            (from the project root)
"""
import os, subprocess, sys, tempfile

root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
ui = open(os.path.join(root, "app/src/main/java/com/aura/player/Ui.java"), encoding="utf-8").read()
i = ui.index("        public boolean swipeFriendly;")
j = ui.index("        @Override\n        public boolean onTouchEvent(MotionEvent motionEvent) {\n            if (swipeFriendly)")
block = ui[i:j]

HARNESS = r'''package com.aura.player;
import android.view.*;
public class Harness {
  static class Parent { boolean disallow; void requestDisallowInterceptTouchEvent(boolean b){disallow=b;} }
  static class Slider {
    float min=-12,max=12,step=0.5f,val=0; float grabDy; Parent par=new Parent(); int cbCount;
    interface Cb{void v(float f, boolean z);} Cb cb=new Cb(){ public void v(float f, boolean z){cbCount++;} };
    int getHeight(){return (int)(170*2.625f);} int getWidth(){return (int)(34*2.625f);} Object getContext(){return null;}
    Parent getParent(){return par;}
    void set(float f){val=Math.max(min,Math.min(max,f));}
    float yOf(float f){float f2=12.0f*Main.I.d; return f2+((1.0f-((f-min)/(max-min)))*(getHeight()-(2.0f*f2)));}
@@BLOCK@@
  }
  static int fails=0;
  static void ck(boolean ok,String m){ if(!ok){fails++;System.out.println("FAIL: "+m);} else System.out.println("ok: "+m);}
  static MotionEvent ev(int a,float x,float y){return new MotionEvent(a,x,y);}
  public static void main(String[] args){
    float d=2.625f; Slider s=new Slider(); s.swipeFriendly=true; float cx=s.getWidth()/2f, cy=s.yOf(0), ty=cy-80*d;
    s.swipeTouch(ev(0,cx,cy)); ck(s.par.disallow,"handle touch protects a vertical drag at first");
    s.swipeTouch(ev(2,cx+3*d,cy+0.5f*d)); ck(s.par.disallow,"under 4 dp: still undecided");
    s.swipeTouch(ev(2,cx+9*d,cy+1*d)); ck(!s.par.disallow,"horizontal move releases the scroller");
    s.swipeTouch(ev(2,cx+40*d,cy+2*d)); s.swipeTouch(ev(1,cx+40*d,cy+2*d));
    ck(s.val==0f && s.cbCount==0,"horizontal swipe that starts on a handle never changes the value");
    s=new Slider(); s.swipeFriendly=true;
    s.swipeTouch(ev(0,cx,cy)); s.swipeTouch(ev(2,cx,cy-10*d)); s.swipeTouch(ev(2,cx,cy-40*d));
    ck(s.par.disallow,"vertical drag keeps the scrollers blocked"); ck(s.val>0f && s.cbCount>0,"drag up raises the gain: "+s.val);
    float v=s.val; s.swipeTouch(ev(1,cx,cy-40*d)); ck(s.val==v,"release keeps the value");
    s=new Slider(); s.swipeFriendly=true; s.swipeTouch(ev(0,cx,ty)); ck(!s.par.disallow,"touch on the track does not block the scroller");
    s.swipeTouch(ev(2,cx+30*d,ty)); s.swipeTouch(ev(1,cx+30*d,ty)); ck(s.val==0f&&s.cbCount==0,"swipe that starts on the track changes nothing");
    s=new Slider(); s.swipeFriendly=true; s.swipeTouch(ev(0,cx,ty)); s.swipeTouch(ev(2,cx,ty+40*d)); s.swipeTouch(ev(1,cx,ty+40*d));
    ck(s.val==0f&&s.cbCount==0,"vertical page scroll that starts on the track changes nothing");
    s=new Slider(); s.swipeFriendly=true; s.swipeTouch(ev(0,cx,ty)); s.swipeTouch(ev(1,cx,ty)); ck(s.val>3f && s.cbCount==1,"tap on the track jumps there: "+s.val);
    s=new Slider(); s.swipeFriendly=true; s.swipeTouch(ev(0,cx,ty)); s.swipeTouch(ev(3,cx,ty)); ck(s.sfMode==0&&s.val==0f,"cancel (scroller took over) resets without a jump");
    s=new Slider(); s.swipeFriendly=true; s.swipeTouch(ev(0,cx,cy)); s.swipeTouch(ev(2,cx,cy-9*d)); s.swipeTouch(ev(2,cx,-500));
    ck(s.val==12f,"clamped to +12: "+s.val);
    s.swipeTouch(ev(2,cx,cy-23.7f*d)); ck(Math.abs(s.val*2-Math.round(s.val*2))<1e-6,"0.5 dB grid: "+s.val);
    System.out.println(fails==0?"ALL SLIDER GESTURE TESTS PASSED":"FAILED "+fails);
    if (fails!=0) System.exit(1);
  }
}
'''
STUBS = {
 "android/view/MotionEvent.java": "package android.view;\npublic class MotionEvent { public static final int ACTION_DOWN=0, ACTION_UP=1, ACTION_MOVE=2, ACTION_CANCEL=3;\n public int a; public float x,y; public MotionEvent(int a,float x,float y){this.a=a;this.x=x;this.y=y;}\n public int getActionMasked(){return a;} public float getX(){return x;} public float getY(){return y;} }\n",
 "android/view/ViewConfiguration.java": "package android.view;\npublic class ViewConfiguration { public static ViewConfiguration get(Object c){return new ViewConfiguration();} public int getScaledTouchSlop(){return 21;} }\n",
 "com/aura/player/Hp.java": "package com.aura.player;\nfinal class Hp { static void tick(Object v){} }\n",
 "com/aura/player/Main.java": "package com.aura.player;\npublic class Main { public static Main I = new Main(); public float d = 2.625f; }\n",
}
tmp = tempfile.mkdtemp(prefix="slidertest_")
for rel, text in STUBS.items():
    p = os.path.join(tmp, rel); os.makedirs(os.path.dirname(p), exist_ok=True); open(p, "w").write(text)
open(os.path.join(tmp, "com/aura/player/Harness.java"), "w").write(HARNESS.replace("@@BLOCK@@", block))
out = os.path.join(tmp, "out"); os.makedirs(out)
srcs = [os.path.join(dp, f) for dp, _, fs in os.walk(tmp) for f in fs if f.endswith(".java")]
subprocess.run(["javac", "-d", out] + srcs, check=True)
r = subprocess.run(["java", "-cp", out, "com.aura.player.Harness"], text=True, capture_output=True)
print("\n".join(l for l in r.stdout.splitlines()))
sys.exit(r.returncode)
