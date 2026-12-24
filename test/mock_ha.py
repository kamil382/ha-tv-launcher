"""Udawany Home Assistant do testów launchera (WebSocket + REST + HLS)."""
import asyncio, datetime, io, json, os, random, sys, time
from aiohttp import web, WSMsgType
from PIL import Image, ImageDraw

TOKEN = "dobry-token"
LOG = open("/tmp/mock.log", "a", buffering=1)
def log(*a): print(time.strftime("%H:%M:%S"), *a, file=LOG)

S = {
 "light.salon": ("on", {"friendly_name": "Lampa salon", "brightness": 180}),
 "light.kuchnia": ("off", {"friendly_name": "Kuchnia"}),
 "switch.ledy": ("on", {"friendly_name": "Ledy salon1", "icon": "mdi:led-strip-variant"}),
 "cover.roleta": ("open", {"friendly_name": "Roleta taras", "current_position": 60}),
 "scene.seans": ("unknown", {"friendly_name": "Seans"}),
 "binary_sensor.drzwi": ("on", {"friendly_name": "Drzwi wejściowe", "device_class": "door"}),
 "binary_sensor.ruch": ("off", {"friendly_name": "Ruch podjazd", "device_class": "motion"}),
 "sensor.prad": ("5452", {"friendly_name": "Użycie prądu", "unit_of_measurement": "W", "device_class": "power"}),
 "sensor.bateria": ("64", {"friendly_name": "Bateria", "unit_of_measurement": "%", "device_class": "battery"}),
 "sensor.kominek": ("15.9", {"friendly_name": "Kominek", "unit_of_measurement": "°C", "device_class": "temperature"}),
 "camera.szeroka": ("idle", {"friendly_name": "Podjazd 16:9"}),
 "camera.stara": ("idle", {"friendly_name": "Stara 4:3"}),
 "switch.nowy": ("off", {"friendly_name": "Nowy kafelek"}),
}
HOLD_STREAM = os.path.exists("/tmp/hold")

def pic(w, h, name):
    im = Image.new("RGB", (w, h), (30, 60, 90)); d = ImageDraw.Draw(im)
    r = h * 0.4; d.ellipse([w/2-r, h/2-r, w/2+r, h/2+r], outline=(255, 220, 60), width=8)
    d.text((20, 20), name + time.strftime(" %H:%M:%S"), fill="white")
    b = io.BytesIO(); im.save(b, "JPEG"); return b.getvalue()

WATCH = []
async def setstate(req):
    e = req.match_info["e"]; v = await req.text(); S[e] = (v, S[e][1])
    for w, i in list(WATCH):
        try: await w.send_json({"id": i, "type": "event", "event": {"c": {e: {"+": {"s": v}}}}})
        except Exception: WATCH.remove((w, i))
    return web.Response(text="ok")
async def ws(req):
    w = web.WebSocketResponse(); await w.prepare(req)
    await w.send_json({"type": "auth_required", "ha_version": "2026.12"})
    m = json.loads((await w.receive()).data)
    ok = m.get("access_token") == TOKEN
    log("AUTH", "ok" if ok else "ZLY TOKEN")
    if not ok:
        await w.send_json({"type": "auth_invalid", "message": "Invalid"}); await w.close(); return w
    await w.send_json({"type": "auth_ok"})
    last = 0
    async for msg in w:
        if msg.type != WSMsgType.TEXT: break
        m = json.loads(msg.data); i = m["id"]
        if i <= last:
            log("ID_REUSE", i, last)
            await w.send_json({"id": i, "type": "result", "success": False, "error": {"code": "id_reuse", "message": "Identifier values have to increase."}}); continue
        last = i; t = m["type"]
        if t == "subscribe_entities":
            WATCH.append((w, i))
            await w.send_json({"id": i, "type": "result", "success": True, "result": None})
            await w.send_json({"id": i, "type": "event", "event": {"a": {e: {"s": S[e][0], "a": S[e][1]} for e in m["entity_ids"] if e in S}}})
        elif t == "camera/stream":
            log("STREAM", m["entity_id"])
            if os.path.exists("/tmp/hold"): log("wstrzymano odpowiedz"); continue
            if os.path.exists("/tmp/nolive"):
                await w.send_json({"id": i, "type": "result", "success": False, "error": {"code": "start_stream_failed", "message": "brak"}}); continue
            f = "stara" if "stara" in m["entity_id"] else "szeroka"
            await w.send_json({"id": i, "type": "result", "success": True, "result": {"url": f"/hls/{f}/index.m3u8"}})
        elif t == "recorder/statistics_during_period":
            e = m["statistic_ids"][0]; res = {}
            if e == "sensor.kominek":
                a = datetime.datetime.fromisoformat(m["start_time"]).timestamp(); a -= a % 3600
                import math
                res[e] = [{"start": int((a+h*3600)*1000), "end": int((a+h*3600+3600)*1000), "mean": 40+25*math.sin(h/4), "min": 35+25*math.sin(h/4), "max": 46+25*math.sin(h/4)} for h in range(168)]
            log("STATS", e, len(res.get(e, []))); await w.send_json({"id": i, "type": "result", "success": True, "result": res})
        elif t == "call_service":
            log("CALL", json.dumps(m)); await w.send_json({"id": i, "type": "result", "success": True, "result": {}})
        else:
            if t == "subscribe_events": SUBS.setdefault(m["event_type"], []).append((w, i))
            await w.send_json({"id": i, "type": "result", "success": True, "result": None})
    return w
SUBS = {}
async def fire(req):
    d = await req.json(); n = 0
    for w, i in SUBS.get(req.match_info["ev"], []):
        if not w.closed: await w.send_json({"id": i, "type": "event", "event": {"data": d}}); n += 1
    return web.json_response({"n": n})
def auth(req):
    a = req.headers.get("Authorization", "")
    return a == "Bearer " + TOKEN
async def states(req):
    if not auth(req): log("REST ZLY TOKEN", req.path); return web.Response(status=401)
    return web.json_response([{"entity_id": e, "state": s, "attributes": a} for e, (s, a) in S.items()])
async def poststate(req):
    log("POST", req.match_info["e"], (await req.text())[:160]); return web.json_response({})
async def delstate(req):
    log("DELETE", req.match_info["e"]); return web.json_response({"message": "Entity removed."})
async def config(req): return web.json_response({"latitude": 52.1, "longitude": 21.0, "location_name": "Dom"})
async def cam(req):
    e = req.match_info["e"]
    return web.Response(body=pic(*((640, 480) if "stara" in e else (1280, 720)), e), content_type="image/jpeg")
def iso(t): return datetime.datetime.fromtimestamp(t, datetime.timezone.utc).isoformat()
async def history(req):
    e = req.query["filter_entity_id"]
    start = datetime.datetime.fromisoformat(req.match_info["t"]).timestamp(); now = time.time()
    days = (now - start) / 86400
    r = web.StreamResponse(); r.content_type = "application/json"; await r.prepare(req)
    n = 0; buf = ["[["]
    if e.startswith("binary") or e.startswith("light") or e.startswith("switch"):
        t = start; on = False
        while t < now:
            buf.append(("," if n else "") + json.dumps({"state": "on" if on else "off", "last_changed": iso(t)})); on = not on; t += random.randint(600, 5400); n += 1
    else:
        step = 3 if e == "sensor.prad" else 120
        t = start; v = 1000.0
        while t < now:
            v = max(0, v + random.uniform(-60, 60))
            if n and n % 9000 == 0: v = 5000
            buf.append(("," if n else "") + '{"state":"%.1f","last_changed":"%s"}' % (v if e == "sensor.prad" else 15 + (v % 300) / 60, iso(t))); t += step; n += 1
            if len(buf) > 2000: await r.write("".join(buf).encode()); buf = []
    buf.append("]]"); await r.write("".join(buf).encode()); await r.write_eof()
    log("HISTORY", e, "%.1f dni" % days, n, "punktow"); return r
app = web.Application()
app.router.add_get("/api/websocket", ws); app.router.add_get("/api/states", states)
app.router.add_post("/api/states/{e}", poststate); app.router.add_delete("/api/states/{e}", delstate); app.router.add_get("/api/config", config)
app.router.add_get("/api/camera_proxy/{e}", cam); app.router.add_get("/api/history/period/{t}", history)
app.router.add_post("/fire/{ev}", fire); app.router.add_post("/set/{e}", setstate); app.router.add_static("/hls", "/tmp/hls")
web.run_app(app, port=int(sys.argv[1]) if len(sys.argv) > 1 else 8123, print=None)
