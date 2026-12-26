"""Controlli musica di Ubuntu (MPRIS): tasti multimediali, cuffie, schermata di blocco, menu del volume."""
import os
import time

from gi.repository import Gio, GLib

from . import APP_ID, mpd

XML = """<node><interface name="org.mpris.MediaPlayer2">
<method name="Raise"/><method name="Quit"/>
<property name="CanQuit" type="b" access="read"/><property name="CanRaise" type="b" access="read"/><property name="HasTrackList" type="b" access="read"/>
<property name="Identity" type="s" access="read"/><property name="DesktopEntry" type="s" access="read"/>
<property name="SupportedUriSchemes" type="as" access="read"/><property name="SupportedMimeTypes" type="as" access="read"/>
</interface><interface name="org.mpris.MediaPlayer2.Player">
<method name="Next"/><method name="Previous"/><method name="Pause"/><method name="PlayPause"/><method name="Stop"/><method name="Play"/>
<method name="Seek"><arg direction="in" type="x"/></method><method name="SetPosition"><arg direction="in" type="o"/><arg direction="in" type="x"/></method>
<method name="OpenUri"><arg direction="in" type="s"/></method><signal name="Seeked"><arg type="x"/></signal>
<property name="PlaybackStatus" type="s" access="read"/><property name="LoopStatus" type="s" access="readwrite"/><property name="Rate" type="d" access="readwrite"/>
<property name="Shuffle" type="b" access="readwrite"/><property name="Metadata" type="a{sv}" access="read"/><property name="Volume" type="d" access="readwrite"/>
<property name="Position" type="x" access="read"/><property name="MinimumRate" type="d" access="read"/><property name="MaximumRate" type="d" access="read"/>
<property name="CanGoNext" type="b" access="read"/><property name="CanGoPrevious" type="b" access="read"/><property name="CanPlay" type="b" access="read"/>
<property name="CanPause" type="b" access="read"/><property name="CanSeek" type="b" access="read"/><property name="CanControl" type="b" access="read"/>
</interface></node>"""
PATH, ROOT, PLAYER = "/org/mpris/MediaPlayer2", "org.mpris.MediaPlayer2", "org.mpris.MediaPlayer2.Player"


class Mpris:
    def __init__(self, player, art, show, quit):
        self.p, self.art, self.show, self.quit = player, art, show, quit
        self.bus, self.sent, self.cover, self.expect = None, {}, (None, None), None
        self.node = Gio.DBusNodeInfo.new_for_xml(XML)
        Gio.bus_own_name(Gio.BusType.SESSION, "org.mpris.MediaPlayer2.mpdcasa", Gio.BusNameOwnerFlags.NONE, self._bus, None, None)
        player.connect("changed", lambda *_: self.update())

    def _bus(self, bus, _):
        self.bus = bus
        for i in self.node.interfaces:
            bus.register_object(PATH, i, self._call, self._get, self._set)
        self.update()

    def _call(self, bus, sender, path, iface, name, args, inv):
        p, a, st = self.p, args.unpack(), self.p.status
        if name == "Raise":
            self.show()
        elif name == "Quit":
            self.quit()
        elif name == "PlayPause" or name == "Play" and not st.going or name == "Pause" and st.going:
            p.toggle()
        elif name == "Next":
            p.next()
        elif name == "Previous":
            p.prev()
        elif name == "Stop":
            p.stop()
        elif name == "Seek":
            p.seek_by(a[0] / 1e6)
        elif name == "SetPosition" and a[0] == self._id() and 0 <= a[1] / 1e6 <= st.duration:
            p.seek(a[1] / 1e6)
        inv.return_value(None)

    def _id(self):
        return f"/me/synology/davidevinavil/Mpd/b{max(0, self.p.status.pos)}"

    def _meta(self):
        s, st = self.p.song, self.p.status
        if not s or st.state == "stop":
            return {"mpris:trackid": GLib.Variant("o", "/org/mpris/MediaPlayer2/TrackList/NoTrack")}
        m = {"mpris:trackid": GLib.Variant("o", self._id()), "xesam:title": GLib.Variant("s", s.title)}
        if s.artist:
            m["xesam:artist"] = GLib.Variant("as", s.artist.split(", "))
        if s.album:
            m["xesam:album"] = GLib.Variant("s", s.album)
        if st.duration > 0:
            m["mpris:length"] = GLib.Variant("x", int(st.duration * 1e6))
        k = self.art.key(s)
        if k and self.cover[0] == k:
            m["mpris:artUrl"] = GLib.Variant("s", GLib.filename_to_uri(self.cover[1]))
        return m

    def _values(self):
        st = self.p.status
        some = st.length > 0 or bool(self.p.dz and self.p.dz.resume)
        return {
            "PlaybackStatus": GLib.Variant("s", "Playing" if st.going else "Paused" if st.state == "pause" else "Stopped"),
            "LoopStatus": GLib.Variant("s", "None" if not st.repeat else "Track" if st.single else "Playlist"),
            "Shuffle": GLib.Variant("b", st.random), "Rate": GLib.Variant("d", 1.0), "MinimumRate": GLib.Variant("d", 1.0), "MaximumRate": GLib.Variant("d", 1.0),
            "Volume": GLib.Variant("d", 1.0 if self.p.deezer or st.volume is None else st.volume / 100),
            "Metadata": GLib.Variant("a{sv}", self._meta()),
            "CanGoNext": GLib.Variant("b", some), "CanGoPrevious": GLib.Variant("b", some), "CanPlay": GLib.Variant("b", some), "CanPause": GLib.Variant("b", some),
            "CanSeek": GLib.Variant("b", st.duration > 0), "CanControl": GLib.Variant("b", True),
        }

    def _get(self, bus, sender, path, iface, name):
        if iface == PLAYER:
            return GLib.Variant("x", int(self.p.now() * 1e6)) if name == "Position" else self._values().get(name)
        return {"Identity": GLib.Variant("s", "MPD"), "DesktopEntry": GLib.Variant("s", APP_ID), "HasTrackList": GLib.Variant("b", False),
                "SupportedUriSchemes": GLib.Variant("as", []), "SupportedMimeTypes": GLib.Variant("as", [])}.get(name) or GLib.Variant("b", True)

    def _set(self, bus, sender, path, iface, name, v):
        p, v = self.p, v.unpack()
        if name == "Volume" and not p.deezer:
            p.volume(max(0, min(100, round(v * 100))))
        elif name == "Shuffle" and v != p.status.random:
            p.random()
        elif name == "LoopStatus" and not p.deezer:
            p.do(lambda m: m.batch([["repeat", "0" if v == "None" else "1"], ["single", "1" if v == "Track" else "0"]]))
        return True

    def update(self):
        if not self.bus:
            return
        s, st = self.p.song, self.p.status
        k = self.art.key(s)
        if k and st.state != "stop" and self.cover[0] != k:
            def got(_, k=k):
                f = self.art.path(k, True)
                if os.path.exists(f) and self.cover[0] != k:
                    self.cover = (k, f)
                    self.update()
            self.art.want(k, s.file, True, got)
        new = self._values()
        diff = {n: v for n, v in new.items() if n not in self.sent or not v.equal(self.sent[n])}
        if diff:
            self.sent = new
            self.bus.emit_signal(None, PATH, "org.freedesktop.DBus.Properties", "PropertiesChanged", GLib.Variant("(sa{sv}as)", (PLAYER, diff, [])))
        # salto nel brano: chi mostra la barra va avvisato
        now, t = self.p.now(), time.monotonic()
        if self.expect and "Metadata" not in diff:
            pos, at, going = self.expect
            if abs(now - pos - (t - at if going else 0)) > 1.5:
                self.bus.emit_signal(None, PATH, PLAYER, "Seeked", GLib.Variant("(x)", (int(now * 1e6),)))
        self.expect = (now, t, st.state == "play")
