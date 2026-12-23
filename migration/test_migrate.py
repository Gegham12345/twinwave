"""Offline migration tests. Simulated USB shell and temporary private app folders."""
import io
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET
import migrate as m

ID='c00b9335-13af-4551-b166-a667aca66105'
FILE=m.DIRS[0]+'/'+ID+'.vcf'
REPLY=m.DIRS[1]+'/'+ID+'.vcf'
CONTACT="BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Գևորգ\r\nTEL:+37400000000\r\nEND:VCARD\r\n".encode()


class FakeUsb(m.Usb):
    def __init__(self,root):
        self.root=root
        self.events=[]
        for app in (m.OLD,m.NEW):
            (root/app).mkdir()
    def private(self,app,command,data=b""):
        # Exercise the actual shell operations against fake app directories.
        return subprocess.run(["sh","-c",command],cwd=self.root/app,input=data,stdout=subprocess.PIPE,check=True).stdout
    def put(self,app,path,data):
        p=self.root/app/path
        p.parent.mkdir(parents=True,exist_ok=True)
        p.write_bytes(data)
    def package(self,app):
        return m.OLD_HASH if app==m.OLD else m.PREVIOUS_HASH if 'install' not in self.events else self.expected
    def call(self,*args,data=b''):
        assert args[0:2]==('install','-r')
        self.events.append("install")
        return b"Success"
    def shell(self,line,data=b''):
        self.events.append(line)
        if 'disable-user' in line:return b"new state: disabled-user"
        return b""


class TestMigration(unittest.TestCase):
    def setUp(self):
        f=tempfile.TemporaryDirectory()
        self.addCleanup(f.cleanup)
        self.root=Path(f.name)
        self.usb=FakeUsb(self.root)
        self.usb.put(m.OLD,FILE,CONTACT)
        self.usb.put(m.OLD,REPLY,CONTACT)
        self.usb.put(m.OLD,m.CARD,('<map><string name="source">'+ID+'</string><string name="card">Test</string>'
                                  '<boolean name="restart" value="true"/><boolean name="requested" value="true"/>'
                                  '<int name="boot" value="8"/><string name="unexpected">test</string></map>').encode())
        self.usb.put(m.OLD,m.ASSIST,b'<map><boolean name="enabled" value="true"/></map>')
        self.usb.expected=m.hashlib.sha256(b"apk").hexdigest()
        (self.root/m.APK).write_bytes(b"apk")
        (self.root/"apk.sha256").write_text(self.usb.expected)

    def test_verified_copy_and_repeat(self):
        for _ in range(2):
            self.assertEqual(m.copy_data(self.usb),[1,1])
        for path in (FILE,REPLY):
            self.assertEqual(self.usb.read(m.NEW,path),CONTACT)
            self.assertEqual(self.usb.read(m.OLD,path),CONTACT)
        root=ET.fromstring(self.usb.read(m.NEW,m.CARD))
        self.assertEqual({x.get("name") for x in root},{"card","source","requested","restart"})
        self.assertEqual(root.find("boolean[@name='requested']").get("value"),"false")
        self.assertEqual(root.find("boolean[@name='restart']").get("value"),"true")
        self.assertIn(ID.encode(),self.usb.read(m.NEW,m.PROFILES))
        self.assertIn(b'true',self.usb.read(m.NEW,m.ASSIST))

    def test_conflict(self):
        self.usb.put(m.NEW,FILE,b"newer")
        with self.assertRaises(RuntimeError):
            m.copy_data(self.usb)
        self.assertEqual(self.usb.read(m.NEW,FILE),b"newer")
        self.assertEqual(self.usb.read(m.OLD,FILE),CONTACT)

    def test_new_settings_win(self):
        self.usb.put(m.NEW,m.CARD,b"<map/>")
        self.usb.put(m.NEW,m.PROFILES,b"<map/>")
        m.copy_data(self.usb)
        for path in (m.PROFILES,m.CARD):
            self.assertEqual(self.usb.read(m.NEW,path),b"<map/>")

    def test_interruption_then_retry(self):
        real=self.usb.private
        def interrupted(app,command,data=b''):
            if data and REPLY in command:
                return real(app,command,data[:4])
            return real(app,command,data)
        with patch.object(self.usb,"private",interrupted):
            with self.assertRaises(subprocess.CalledProcessError):
                m.copy_data(self.usb)
        self.assertIsNone(self.usb.read(m.NEW,REPLY))
        self.assertEqual(self.usb.read(m.OLD,REPLY),CONTACT)
        m.copy_data(self.usb)
        self.assertEqual(self.usb.read(m.NEW,REPLY),CONTACT)

    def test_cancel_and_disable(self):
        with patch.object(m,"Usb",return_value=self.usb),patch.object(m,"HERE",self.root),patch.object(m.sys,"argv",["test"]):
            with patch("builtins.input",return_value=""):
                m.run()
            self.assertFalse(self.usb.events)
            with patch("builtins.input",side_effect=["COPY","HIDE"]):
                m.run()
            self.assertEqual(self.usb.events[-1],"pm disable-user --user 0 "+m.OLD)
            self.assertIn("install",self.usb.events)
            self.assertFalse(any("uninstall" in s for s in self.usb.events))

    def test_unsupported_apk_and_modified_bundle(self):
        with patch.object(m,"Usb",return_value=self.usb),patch.object(m,"HERE",self.root),patch.object(m.sys,"argv",["test"]):
            with patch.object(self.usb,"package",return_value="different"),self.assertRaises(RuntimeError):
                m.run()
            (self.root/m.APK).write_bytes(b"changed")
            with self.assertRaises(RuntimeError):m.run()
        self.assertFalse(self.usb.events)


if __name__=="__main__":
    unittest.main()
