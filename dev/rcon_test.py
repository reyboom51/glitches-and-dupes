"""Smoke test: start the dedicated server with the mod, run the help command, build a hopper rig."""
import socket, struct, sys, time

def connect():
    for _ in range(600):
        try:
            s = socket.create_connection(("127.0.0.1", 25575), timeout=600)
            return s
        except OSError:
            time.sleep(2)
    sys.exit("rcon never came up")

def packet(s, rid, typ, body):
    data = struct.pack("<ii", rid, typ) + body.encode() + b"\x00\x00"
    s.sendall(struct.pack("<i", len(data)) + data)
    ln = struct.unpack("<i", recv(s, 4))[0]
    resp = recv(s, ln)
    return resp[8:-2].decode(errors="replace")

def recv(s, n):
    b = b""
    while len(b) < n:
        c = s.recv(n - len(b))
        if not c:
            raise EOFError
        b += c
    return b
s = connect()
packet(s, 1, 3, "test")
n = [10]
def cmd(c):
    n[0] += 1
    out = packet(s, n[0], 2, c)
    print(f"> {c}\n  {out}", flush=True)
    return out

out = cmd("glitchdupes")
print("COMMAND OK" if "Glitches & Dupes" in out else "COMMAND MISSING")
cmd("forceload add 0 0")
# Chest Snap rig: chest on hopper draining into chest, check hopper accessor path at runtime
cmd("setblock 0 100 0 minecraft:chest")
cmd("setblock 0 99 0 minecraft:hopper")
cmd("setblock 0 98 0 minecraft:chest")
cmd("item replace block 0 100 0 container.0 with minecraft:diamond 64")
time.sleep(3)
cmd("data get block 0 98 0 Items")
cmd("stop")
