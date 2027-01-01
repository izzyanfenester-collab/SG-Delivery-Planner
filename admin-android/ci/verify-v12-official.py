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
NEW = Path("dist/SG-Delivery-Private-Admin-V1.2-Official.apk")
OLD = Path(os.environ["RUNNER_TEMP"])/"admin-v11-release.apk"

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

assert "1" in [shell("getprop",k) for k in ("ro.kernel.qemu","ro.boot.qemu")], "Requires a disposable Android emulator"
shell("settings","put","system","screen_off_timeout","1800000")
shell("svc","power","stayon","true")
shell("input","keyevent","KEYCODE_WAKEUP")
shell("wm","dismiss-keyguard")
shell("locksettings","set-disabled","false")
emulator_pin=str(100000+secrets.randbelow(900000))
shell("locksettings","set-pin",emulator_pin)
time.sleep(1)
assert "Success" in adb("install","-t",OLD)
original=fingerprint()
expect("V1.1 Official • Administrator only","Unlock admin panel")
shell("am","force-stop",PKG)
assert "Success" in adb("install","-r","-t",NEW)
assert fingerprint()==original
print("PASS installed signed V1.1, upgraded in place to V1.2, same Android Keystore fingerprint",flush=True)
expect("V1.2 Official • Administrator only","Unlock admin panel")
touch("Unlock admin panel")
time.sleep(1)
shell("input","keyevent",*["KEYCODE_"+d for d in emulator_pin],"KEYCODE_ENTER")
time.sleep(1)
expect("Generate activation code","Manage devices")
width,height=map(int,re.findall(r"(\d+)x(\d+)",shell("wm","size"))[-1])
for _ in range(6):
    if any(txt(n)=="Manage Sellers" for n in ui()):break
    shell("input","swipe",width//2,9*height//10,width//2,2*height//5,550)
    time.sleep(.6)
touch("Manage Sellers")
expect("Manage Sellers","Connect seller administration","Connect")
assert any(txt(n)=="Admin email" and n.get("enabled")=="true" for n in ui())
print("PASS native locked admin, original runner controls preserved, separate Manage Sellers login",flush=True)
shell("am","force-stop",PKG)
assert fingerprint()==original
print("PASS fingerprint survives relaunch of the original Official package",flush=True)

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

shell("am","start","-W","-n",PKG+".uitest/"+NAMESPACE+".SellerPolicyProbe")
expect("PASS 1000 unique secure seller passwords · OFFICIAL scope")
print("PASS secure seller passwords and production-email checks",flush=True)

# Actual seller UI with synthetic rows through debug fixture only. No cloud sign-in
# or positive action is performed here; reset/revoke are not triggered.
shell("am","force-stop",PKG+".uitest")
shell("am","start","-W","-n",PKG+".uitest/"+NAMESPACE+".SellerUiProbe")
expect("Manage Sellers","Add Seller · Generate Password")
touch("Add Seller · Generate Password")
expect("Add seller account","Generate Password","Cancel")
touch("Cancel")
print("PASS actual Add Seller password generation dialog opens and cancels",flush=True)
def seek(label):
    for _ in range(8):
        if any(txt(n).casefold()==label.casefold() for n in ui()):return
        shell("input","swipe",width//2,9*height//10,width//2,2*height//5,550)
        time.sleep(.6)
    raise AssertionError("Could not scroll to "+label)
seek("Revoke seller access")
touch("Revoke seller access")
expect("Revoke seller access?","Revoke","Cancel")
touch("Cancel")
seek("Reset password")
touch("Reset password")
expect("Send password reset?","Send reset email","Cancel")
touch("Cancel")
seek("Restore seller access")
touch("Restore seller access")
expect("Restore seller access?","Restore","Cancel")
touch("Cancel")
print("PASS actual seller revoke, reset email and restore dialogs require confirmation; cancelled all",flush=True)

