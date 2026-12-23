"""Exercise three real, signed builds and native touch events on the debug fixture."""
import hashlib
import os
from pathlib import Path
import re
import secrets
import subprocess
import time
import xml.etree.ElementTree as ET

PKG = "com.izzyan.sgdeliveryadmin.testing"
NAMESPACE = "com.izzyan.sgdeliveryadmin"
FIRST = Path(os.environ["RUNNER_TEMP"]) / "admin-v1/SG-Delivery-Private-Admin-V1-TESTING.apk"
PREVIOUS = Path(os.environ["RUNNER_TEMP"]) / "admin-v11/SG-Delivery-Private-Admin-V1.1-TESTING.apk"
NEW = Path("dist/SG-Delivery-Private-Admin-V1.1-Official.apk")

def adb(*args):
    return subprocess.check_output(["adb", *map(str,args)], text=True, timeout=100).strip()

def shell(*args):
    return adb("shell",*args)

def ui():
    path = "/data/local/tmp/sg-card.xml"
    for _ in range(5):
        shell("rm","-f",path)
        shell("uiautomator","dump",path)
        if "ok" in shell("test -s "+path+" && echo ok || echo retry"):
            xml = adb("exec-out","cat",path)
            shell("rm","-f",path)
            return list(ET.fromstring(xml).iter("node"))
        time.sleep(.7)
    raise AssertionError("UI snapshot unavailable")

def txt(n):
    return n.get('text','').strip()

def expect(*labels):
    for _ in range(4):
        nodes=ui()
        found={txt(n).casefold() for n in nodes}
        if all(label.casefold() in found for label in labels):
            return nodes
        time.sleep(.6)
    raise AssertionError("Expected "+repr(labels)+" in "+repr([t[:38] for t in found if t and not re.search('[0-9a-f]{32}',t)]))

def touch(label,hold=False):
    node=next(n for n in expect(label) if txt(n).casefold()==label.casefold())
    x1,y1,x2,y2=map(int,re.findall(r'\d+',node.get('bounds')))
    x,y=(x1+x2)//2,(y1+y2)//2
    if hold: shell('input','swipe',x,y,x,y,950)
    else: shell('input','tap',x,y)
    time.sleep(.45)

def unlock_fixture_if_needed():
    # A fresh AVD can relock when its first credential is enrolled. Use only
    # the PIN set by this test and only on the emulator SystemUI lock screen.
    shell("input","keyevent","KEYCODE_WAKEUP")
    nodes = ui()
    def on_lock_screen(node):
        rid=node.get('resource-id','').lower()
        return node.get('package')=="com.android.systemui" and any(
            word in rid for word in ("keyguard","lockscreen","lock_icon","pinentry","pin_entry","bouncer"))
    if not any(on_lock_screen(n) for n in nodes):
        policy=shell("dumpsys","window","policy")
        if not re.search(r'(?:mShowingLockscreen|isStatusBarKeyguard|mKeyguardShowing|showing)=true',policy):
            return
    shell("wm","dismiss-keyguard")
    time.sleep(.8)
    def has_pin_pad(nodes):
        return any(n.get("package")=="com.android.systemui" and (
            n.get("resource-id","").lower().endswith(("/pinentry","/pin_entry","/key7","/keyguard_pin_view"))
            or "enter pin" in txt(n).lower()) for n in nodes)
    nodes=ui()
    if not has_pin_pad(nodes):
        if any(n.get("package")==PKG for n in nodes):
            return
        width,height=map(int,re.findall(r"(\d+)x(\d+)",shell("wm","size"))[-1])
        shell("input","swipe",width//2,4*height//5,width//2,height//6,350)
        time.sleep(.8)
        nodes=ui()
    if not has_pin_pad(nodes):
        if not any(on_lock_screen(n) for n in nodes):
            return
        raise AssertionError("Emulator PIN pad unavailable")
    shell("input","keyevent",*["KEYCODE_"+d for d in emulator_pin],"KEYCODE_ENTER")
    time.sleep(1.4)
    print("PASS unlocked fresh test emulator with its own screen credential",flush=True)

def fingerprint():
    component=PKG+"/"+NAMESPACE+".MainActivity"
    shell("am","start","-W","-n",component)
    if not any(txt(n)=="Admin device fingerprint" for n in ui()):
        unlock_fixture_if_needed()
        shell("am","start","-W","-n",component)
    nodes=expect("Admin device fingerprint")
    ids=[txt(n) for n in nodes if re.fullmatch("[0-9a-f]{64}",txt(n))]
    if len(ids)!=1: raise AssertionError("Expected one Keystore fingerprint")
    return ids[0]

assert hashlib.sha256(PREVIOUS.read_bytes()).hexdigest()=="4ecd56e00706d29dbe614214044f517f213004a5fb4f360acb18a93cfe00b9c4"
assert hashlib.sha256(FIRST.read_bytes()).hexdigest()=="8bb7d227c1df4b522980156692a1a67ceb7e090a48e22e08d191081ad2e2ac6b"
assert "1" in [shell("getprop",k) for k in ("ro.kernel.qemu","ro.boot.qemu")], "Requires a disposable Android emulator"
shell("settings","put","system","screen_off_timeout","1800000")
shell("svc","power","stayon","true")
shell("input","keyevent","KEYCODE_WAKEUP")
shell("wm","dismiss-keyguard")
shell("locksettings","set-disabled","false")
emulator_pin=str(100000+secrets.randbelow(900000))
shell("locksettings","set-pin",emulator_pin)
time.sleep(1)
assert "Success" in adb("install","-t",FIRST)
original=fingerprint()
shell("am","force-stop",PKG)
assert "Success" in adb("install","-r","-t",PREVIOUS)
assert "versionCode=2 " in shell("dumpsys","package",PKG)
assert fingerprint()==original
print("PASS signed V1 to V1.1 TESTING update. Admin fingerprint preserved.",flush=True)
shell("am","force-stop",PKG)
assert "Success" in adb("install","-r",NEW)
assert "versionCode=3 " in shell("dumpsys","package",PKG)
assert fingerprint()==original
expect("V1.1 Official • Administrator only","Unlock admin panel")
shell("am","force-stop",PKG)
assert fingerprint()==original
print("PASS signed V1.1 TESTING to Official update and relaunch. Same admin fingerprint.",flush=True)

shell("am","force-stop",PKG)
assert "Success" in adb("install","-t","admin-android/app/build/outputs/apk/debug/app-debug.apk")
shell("am","start","-W","-n",PKG+".uitest/"+NAMESPACE+".RunnerGestureProbe")
expect("Actions 0","Revoked","Unrevoke access")
touch("CI Runner")
expect("Actions 0","Revoked")
touch("Unrevoke access")
expect("Restore Live Traffic?")
touch("Cancel")
expect("Actions 0","Revoked")
touch("Unrevoke access")
touch("Unrevoke")
expect("Actions 1","Active","Revoke access")
print("PASS Unrevoke cancel and confirm on revoked card",flush=True)
touch("CI Runner",True)
expect("Delete runner?")
touch("Cancel")
expect("Actions 1","Active")
print("PASS Long press active card then cancel preserves it",flush=True)
touch("Revoke access")
touch("Revoke")
expect("Actions 2","Revoked","Unrevoke access")
touch("Unrevoke access",True)
expect("Delete runner?")
touch("Cancel")
expect("Actions 2","Revoked")
touch("CI Runner",True)
expect("Delete runner?")
touch("Delete runner")
expect("Actions 3","No registered devices.")
print("PASS Revoke, long press on a child button, long press revoked runner and confirm delete",flush=True)
