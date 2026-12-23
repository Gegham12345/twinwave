#!/usr/bin/env python3
"""USB-only transfer between two specific debuggable Twinwave builds owned by the user."""
import hashlib
import os
from pathlib import Path
import re
import shlex
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET

HERE = Path(__file__).resolve().parent
OLD = "app.twinwave"
NEW = "app.twinwave.next"
APK = "Twinwave-0.11.1-debug.apk"
OLD_HASH = "6418a1b5982afa57cbea76e0e25a3a4c55af54b096e51479b17989f400926e0d"
PREVIOUS_HASH = "2d5c6221600ab94b7afdec2e1913432212d28f31f59fa26853512ac113b6d130"
CARD = "shared_prefs/approved-card.xml"
ASSIST = "shared_prefs/tap-assist-ui.xml"
PROFILES = "shared_prefs/profiles.xml"
DIRS = ["no_backup/my-cards","no_backup/background-inbox"]
UUID = r"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"


def require(ok,message):
    if not ok:
        raise RuntimeError(message)


def adb_path():
    name="adb.exe" if os.name=="nt" else "adb"
    for path in [HERE/"platform-tools"/name,HERE/name,
                 Path(os.getenv("ANDROID_HOME",str(Path.home()/"Android/Sdk")))/"platform-tools"/name,
                 Path.home()/"Library/Android/sdk/platform-tools"/name,
                 Path(os.getenv("LOCALAPPDATA",str(Path.home())))/"Android/Sdk/platform-tools"/name]:
        if path.is_file():
            return str(path)
    require(shutil.which(name),"Install Android SDK Platform Tools and place the platform-tools folder beside migrate.py.")
    return shutil.which(name)


class Usb:
    def __init__(self):
        self.adb=adb_path()
        self.serial=None
        state=self.call("get-serialno").strip().decode()
        require(state and state!="unknown","Connect one unlocked Android phone with USB debugging authorized.")
        self.serial=state
        require(self.shell("am get-current-user").strip()==b"0","Use the owner profile on your Pixel.")

    def call(self,*args,data=b""):
        selector=["-s",self.serial] if self.serial else ["-d"]
        res=subprocess.run([self.adb]+selector+list(args),input=data,capture_output=True,timeout=180)
        require(res.returncode==0,"USB command failed. Check one connected phone, authorize debugging and use the original debug apps.")
        return res.stdout

    def shell(self,line,data=b""):
        return self.call("shell","-T",line,data=data)

    def package(self,app):
        require(app in (OLD,NEW),"Unexpected app")
        known=self.shell("pm list packages --user 0 "+app).splitlines()
        if ("package:"+app).encode() not in known:
            return None
        apk=self.shell("pm path --user 0 "+app).decode().splitlines()
        require(len(apk)==1 and apk[0].startswith("package:") and apk[0].endswith("/base.apk"),"Unexpected package layout.")
        return self.shell("sha256sum "+shlex.quote(apk[0][8:])).split()[0].decode()

    def private(self,app,command,data=b""):
        require(app in (OLD,NEW),"Unexpected package")
        return self.shell("run-as "+app+" sh -c "+shlex.quote(command),data)

    def stop(self,app):
        self.shell("am force-stop --user 0 "+app)
        self.private(app,"test -d .")

    def names(self,folder):
        require(folder in DIRS,"Invalid folder")
        names=self.private(OLD,'if [ -d '+folder+' ]; then ls -1 '+folder+'; fi').decode().splitlines()
        return [n for n in names if re.fullmatch(UUID+r"\.vcf",n)]

    def read(self,app,path):
        # Only fixed settings names and UUID vCards enter these commands.
        require(path in (CARD,ASSIST,PROFILES) or
                (str(Path(path).parent).replace(os.sep,"/") in DIRS and re.fullmatch(UUID+r"\.vcf",Path(path).name)),
                "Unexpected data file")
        file=shlex.quote(path)
        backup=('if [ -f '+file+'.bak ]; then cat '+file+'.bak; exit $?; fi; ') if path.endswith(".xml") else ''
        data=self.private(app,backup+'if [ -f '+file+' ]; then cat '+file+'; else printf MISSING; fi')
        if data==b"MISSING": return None
        require(0<len(data)<=4*1024*1024,"Empty or oversized Twinwave file. Original retained.")
        return data

    def add(self,path,data):
        existing=self.read(NEW,path)
        if existing is not None:
            return existing==data
        folder=path.rsplit('/',1)[0]
        # Atomic, no replacement. A failed copy is removed and can be retried.
        cmd=('set -e; umask 077; mkdir -p '+folder+'; temp='+path+'.transfer-$$; '
             'trap \'rm -f "$temp"\' EXIT; cat > "$temp"; '
             'test "$(wc -c < "$temp")" -eq '+str(len(data))+'; '
             'test ! -e '+path+'; mv -n "$temp" '+path)
        self.private(NEW,cmd,data)
        require(self.read(NEW,path)==data,"Copy verification failed. Leave both apps installed and retry.")
        return True

    def open(self):
        self.shell("am start --user 0 -n "+NEW+"/app.twinwave.MainActivity")


def preferences(data,allowed):
    require(b"<!DOCTYPE" not in data.upper(),"Unexpected settings format")
    root=ET.fromstring(data)
    require(root.tag=="map","Unexpected settings file")
    clean=ET.Element("map")
    for child in root:
        name=child.get("name")
        if child.tag==allowed.get(name):
            require(not list(child),"Unsupported preference")
            if child.tag=="boolean":
                require(child.get("value") in ("true","false"),"Invalid preference")
            if name=="source":
                require(re.fullmatch(UUID,child.text or ""),"Invalid profile ID")
            clean.append(child)
    return clean


def xml(root):
    return ET.tostring(root,encoding="utf-8",xml_declaration=True)


def copy_data(usb):
    counts=[]
    ids=[]
    for folder in DIRS:
        names=usb.names(folder)
        for name in names:
            path=folder+"/"+name
            data=usb.read(OLD,path)
            require(data and data.startswith(b"BEGIN:VCARD") and data.rstrip().endswith(b"END:VCARD"),
                    "An original contact could not be read. Nothing was removed.")
            require(usb.add(path,data),"A card with the same identifier differs. Both versions were preserved. Review before trying again.")
            if folder==DIRS[0]: ids.append(name[:-4])
        counts.append(len(names))
    source=None
    old=usb.read(OLD,CARD)
    if old:
        prefs=preferences(old,{"card":"string","source":"string","page":"string","restart":"boolean"})
        source=prefs.findtext("string[@name='source']")
        if len(prefs):
            ET.SubElement(prefs,"boolean",name="requested",value="false")
            if not usb.add(CARD,xml(prefs)): print("Kept your newer background settings.")
    old=usb.read(OLD,ASSIST)
    if old:
        prefs=preferences(old,{"enabled":"boolean"})
        if len(prefs) and not usb.add(ASSIST,xml(prefs)): print("Kept your newer Tap assist settings.")
    if source not in ids: source=ids[0] if len(ids)==1 else None
    if source and usb.read(NEW,PROFILES) is None:
        root=ET.Element("map")
        ET.SubElement(root,"string",name="chosen").text=source
        usb.add(PROFILES,xml(root))
    print("Verified %d saved profiles and %d inbox cards."%tuple(counts))
    return counts


def run():
    print("Twinwave 0.10 to 0.11.1   /   Local USB migration")
    print("Connect just your unlocked Pixel. Use a trusted computer and accept its USB debugging prompt.")
    usb=Usb()
    require(usb.package(OLD)==OLD_HASH,"The original 0.10 debug APK was not found. No changes made.")
    if sys.argv[1:]==["--restore"]:
        usb.shell("pm enable --user 0 "+OLD)
        print("0.10 is enabled again. Use only one app for background exchange.")
        return
    require(not sys.argv[1:],"Unexpected arguments")
    apk=HERE/APK
    expected=(HERE/"apk.sha256").read_text().strip()
    require(re.fullmatch("[a-f0-9]{64}",expected) and hashlib.sha256(apk.read_bytes()).hexdigest()==expected,
            "The included APK is missing or changed. Extract the original USB kit again.")
    installed=usb.package(NEW)
    require(installed in (None,PREVIOUS_HASH,expected),"A different version is installed. No changes made.")
    print("This installs or updates 0.11.1, stops both apps and copies profiles, inbox and compatible preferences.")
    print("Save any edits first. Data passes through this computer in memory only. Existing cards will not be overwritten.")
    if input("Type COPY to continue > ").strip()!="COPY": return
    if installed!=expected:
        require(b"Success" in usb.call("install","-r",str(apk)),"Android could not install the update.")
    require(usb.package(NEW)==expected and usb.package(OLD)==OLD_HASH,"Installed app verification failed.")
    usb.stop(OLD)
    usb.stop(NEW)
    copy_data(usb)
    usb.open()
    print("Review Profiles and Inbox on your phone before continuing. The old installation is still intact.")
    if input("Type HIDE to disable 0.10 and leave one Twinwave icon, or press Enter to keep both > ").strip()=="HIDE":
        require(usb.package(OLD)==OLD_HASH,"The old app changed. It was left enabled.")
        result=usb.shell("pm disable-user --user 0 "+OLD)
        require(b"disabled-user" in result,"Could not confirm that 0.10 was disabled. Check Settings > Apps.")
        print("0.10 is disabled. Restore later with migrate.py --restore or Android app settings.")
    print("Review Background exchange before enabling it. Turn off USB debugging when finished.")


if __name__=="__main__":
    try:
        run()
    except (KeyboardInterrupt,EOFError):
        print("Stopped. No uninstall was requested.")
        sys.exit(1)
    except (OSError,RuntimeError,subprocess.SubprocessError,ET.ParseError,ValueError,IndexError) as e:
        print("Stopped.",str(e) if isinstance(e,RuntimeError) else "Check the kit files and USB connection.")
        print("No uninstall was requested. Keep the original app and retry after resolving the issue.")
        sys.exit(1)
