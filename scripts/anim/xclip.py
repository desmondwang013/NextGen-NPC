"""Reads and writes the game's text .x animation clips, and poses the body mesh inside them (numpy only).

Row vectors, as DirectX: world = local * parent's world. Rotations in keys are w,x,y,z.
"""
import re
from pathlib import Path
import numpy as np

BOB = Path(__import__("os").environ["LLMNPC_GAME"] + r"/media/anims_X/Bob")
NUM = re.compile(r"-?\d+\.?\d*(?:[eE][-+]?\d+)?")


def nums(text):
    return np.array([float(v) for v in NUM.findall(text)])


def q2m(q):
    """Quaternion (w,x,y,z) to a 3x3 for column vectors."""
    w, x, y, z = np.asarray(q, float) / np.linalg.norm(q)
    return np.array([[1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
                     [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
                     [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)]])


def m2q(m):
    t = np.trace(m)
    if t > 0:
        s = np.sqrt(t + 1) * 2
        q = [s / 4, (m[2, 1] - m[1, 2]) / s, (m[0, 2] - m[2, 0]) / s, (m[1, 0] - m[0, 1]) / s]
    else:
        i = int(np.argmax(np.diag(m))); j, k = (i + 1) % 3, (i + 2) % 3
        s = np.sqrt(max(1e-12, 1 + m[i, i] - m[j, j] - m[k, k])) * 2
        q = [0.0] * 4
        q[0] = (m[k, j] - m[j, k]) / s; q[i + 1] = s / 4
        q[j + 1] = (m[j, i] + m[i, j]) / s; q[k + 1] = (m[k, i] + m[i, k]) / s
    q = np.array(q)
    return q / np.linalg.norm(q)


def slerp(a, b, t):
    d = float(np.dot(a, b))
    if d < 0: b, d = -b, -d
    if d > 0.9995:
        q = a + t * (b - a)
        return q / np.linalg.norm(q)
    th = np.arccos(d)
    return (np.sin((1 - t) * th) * a + np.sin(t * th) * b) / np.sin(th)


class Clip:
    def __init__(self, path):
        self.path = Path(path)
        self.text = self.path.read_text(encoding="latin1")
        self.frames()
        self.keys()

    def frames(self):
        self.parent, self.rest, self.order = {}, {}, []
        body = self.text[self.text.index("\nFrame ") if "\nFrame " in self.text else 0:]
        end = body.find("AnimTicksPerSecond")
        body = body[:end if end > 0 else None]
        stack = []
        for tok in re.finditer(r"FrameTransformMatrix\s*\{([^}]*)\}|(\w+)\s+([\w-]*)\s*\{|\{([^{}]*)\}|(\})", body):
            if tok.group(1) is not None:
                self.rest[stack[-1]] = nums(tok.group(1))[:16].reshape(4, 4)
            elif tok.group(2):
                name = tok.group(3) if tok.group(2) == "Frame" else None
                if name:
                    self.parent[name] = next((s for s in reversed(stack) if s), None); self.order.append(name)
                stack.append(name)
            elif tok.group(5):
                if stack: stack.pop()
        self.stackleft = stack

    def keys(self):
        i = self.text.rindex("AnimationSet ")
        self.name = re.match(r"AnimationSet\s+(\S+)", self.text[i:]).group(1)
        t = re.search(r"\nAnimTicksPerSecond\s*\{\s*(\d+)", self.text)
        self.tps = int(t.group(1)) if t else 4800
        self.anim = {}
        for block in re.split(r"\n\s*Animation\s*\{", self.text[i:])[1:]:
            bone = None
            for ref in re.findall(r"\{\s*([A-Za-z_]\w*)\s*\}", block): bone = ref
            tracks = {}
            for kind, body in re.findall(r"AnimationKey\s*\w*\s*\{\s*(\d+)\s*;([^}]*)\}", block):
                v = nums(body); n = int(v[0]); v = v[1:].reshape(n, -1)
                tracks[int(kind)] = (v[:, 0], v[:, 2:])
            self.anim[bone] = tracks
        self.end = max(tr[k][0][-1] for tr in self.anim.values() for k in tr)

    def local(self, bone, tick):
        tr = self.anim.get(bone)
        if not tr: return self.rest[bone]
        def at(kind):
            ts, vs = tr[kind]; j = np.searchsorted(ts, tick)
            if j <= 0: return vs[0]
            if j >= len(ts): return vs[-1]
            f = (tick - ts[j - 1]) / (ts[j] - ts[j - 1])
            return slerp(vs[j - 1], vs[j], f) if kind == 0 else vs[j - 1] * (1 - f) + vs[j] * f
        m = np.eye(4)
        m[:3, :3] = SIGN(at(0)) * at(1)[:, None]
        m[3, :3] = at(2)
        return m

    def pose(self, tick):
        return {b: self.local(b, tick) for b in self.order}

    def world(self, pose):
        w = {}
        for b in self.order:
            p = self.parent[b]
            w[b] = pose[b] @ w[p] if p else pose[b]
        return w

    def mesh(self):
        i = self.text.index(" Mesh Body {"); t = self.text[i:self.text.index("\nAnimTicksPerSecond", i)]
        head = t[t.index("{") + 1:t.index("MeshNormals")]
        v = nums(head); n = int(v[0]); verts = v[1:1 + 3 * n].reshape(n, 3); rest = v[1 + 3 * n:]
        nf = int(rest[0]); faces, k = [], 1
        for _ in range(nf):
            c = int(rest[k]); faces.append([int(a) for a in rest[k + 1:k + 1 + c]]); k += 1 + c
        W, O, B = [], [], []
        for blk in re.findall(r"SkinWeights\s*\{([^}]*)\}", t):
            name = re.search(r'"([^"]+)"', blk).group(1); v = nums(blk[blk.rindex('"') + 1:]); m = int(v[0])
            w = np.zeros(n); w[v[1:1 + m].astype(int)] = v[1 + m:1 + 2 * m]
            B.append(name); W.append(w); O.append(v[1 + 2 * m:1 + 2 * m + 16].reshape(4, 4))
        return verts, faces, B, np.array(W), np.array(O)


def SIGN(q):
    """The key's quaternion as a row-vector 3x3 (set by check())."""
    return q2m(q) if CONJ else q2m(q).T


CONJ = True


def skin(mesh, world):
    verts, _, B, W, O = mesh
    h = np.c_[verts, np.ones(len(verts))]; out = np.zeros((len(verts), 3))
    for b, w, o in zip(B, W, O):
        if b in world: out += w[:, None] * (h @ (o @ world[b]))[:, :3]
    return out
