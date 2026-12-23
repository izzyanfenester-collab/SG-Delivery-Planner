"""Exercise three real, signed builds and native touch events on the debug fixture."""
import hashlib
import os
from pathlib import Path
import re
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

def fingerprint():
    shell("am","start","-W","-n",PKG+"/"+NAMESPACE+".MainActivity")
    nodes=expect("Admin device fingerprint")
    ids=[txt(n) for n in nodes if re.fullmatch("[0-9a-f]{64}",txt(n))]
    if len(ids)!=1: raise AssertionError("Expected one Keystore fingerprint")
    return ids[0]

assert hashlib.sha256(PREVIOUS.read_bytes()).hexdigest()=="4ecd56e00706d29dbe614214044f517f213004a5fb4f360acb18a93cfe00b9c4"
assert hashlib.sha256(FIRST.read_bytes()).hexdigest()=="8bb7d227c1df4b522980156692a1a67ceb7e090a48e22e08d191081ad2e2ac6b"
shell("input","keyevent","KEYCODE_WAKEUP")
shell("wm","dismiss-keyguard")
shell("locksettings","set-disabled","false")
shell("locksettings","set-pin","184316")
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
