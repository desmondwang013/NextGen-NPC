"""Our own two-person clips: a hug and a kiss, written as keyframes on the game's skeleton.

    couple.py preview   contact sheets of both bodies, from the side, front and the game's camera
    couple.py write     the .x clips into game/LLMNPC/42/media/anims_X/Bob

The pose starts from the game's idle stance; everything else is computed: a step in, the bend of the back, the turn of
the head, and arms solved (two-bone reach) to points on the partner. The game pushes two characters apart below 0.48
tiles (0.24 each, IsoMovingObject.separate), so they stand 0.6 apart (0.4 in these units: 1 unit = 1.5 tiles,
LLMNPC_Moments.HUG_GAP) and the closeness is in the clip.
Each role faces -z; the partner is the same space turned half round at z = -D.
"""
import sys
from pathlib import Path
import numpy as np
from PIL import Image, ImageDraw
import xclip as x

D = 0.4
OUT = Path(__file__).resolve().parents[2] / "game/LLMNPC/42/media/anims_X/Bob"
base = x.Clip(x.BOB / "Bob_Idle.x")
IDLE = base.pose(0)
MESH = x.Clip(x.BOB / "Bob_IdlePackBox.x").mesh()
ARM = {"L": ("Bip01_L_UpperArm", "Bip01_L_Forearm", "Bip01_L_Hand"), "R": ("Bip01_R_UpperArm", "Bip01_R_Forearm", "Bip01_R_Hand")}
LEG = {"L": ("Bip01_L_Thigh", "Bip01_L_Calf", "Bip01_L_Foot"), "R": ("Bip01_R_Thigh", "Bip01_R_Calf", "Bip01_R_Foot")}


def rot(axis, deg):
    a = np.radians(deg) / 2; ax = np.asarray(axis, float); ax = ax / np.linalg.norm(ax)
    return x.q2m([np.cos(a), *(np.sin(a) * ax)]).T          # row vectors


def between(a, b):
    a, b = a / np.linalg.norm(a), b / np.linalg.norm(b)
    c = np.cross(a, b); s = np.linalg.norm(c)
    return np.eye(3) if s < 1e-7 else rot(c, np.degrees(np.arctan2(s, a @ b)))


def turn(pose, bone, r):
    """Turns a bone (and all it carries) by r about its own joint, r given in world axes."""
    w = base.world(pose); p = base.parent[bone]
    m = w[bone].copy(); m[:3, :3] = m[:3, :3] @ r
    pose[bone] = m @ np.linalg.inv(w[p])


def reach(pose, bones, target, pole):
    """Upper and lower bone so that the end joint is at target, the middle joint towards pole."""
    a, b, c = bones; w = base.world(pose); A, B, C = (w[k][3, :3] for k in bones)
    l1, l2 = np.linalg.norm(B - A), np.linalg.norm(C - B)
    v = np.asarray(target, float) - A; d = min(max(np.linalg.norm(v), abs(l1 - l2) + 1e-3), (l1 + l2) * 0.995); u = v / np.linalg.norm(v)
    p = np.asarray(pole, float); p = p - (p @ u) * u; p /= np.linalg.norm(p)
    k = (l1 * l1 - l2 * l2 + d * d) / (2 * d); h = np.sqrt(max(0, l1 * l1 - k * k))
    turn(pose, a, between(B - A, u * k + p * h))
    w = base.world(pose); turn(pose, b, between(w[c][3, :3] - w[b][3, :3], A + u * d - w[b][3, :3]))


def build(s, amt=1.0, arms=None, headamt=None, sway=0.0, steps=None, pull=0.0):
    """One pose from a role's settings s; amt 0 = the idle stance, 1 = fully in it. arms, headamt: their own amounts."""
    arms = amt if arms is None else arms; headamt = amt if headamt is None else headamt
    if pull:                                                 # drawn in: the settings under "pull" are added on top
        s = dict(s)
        for k, v in s.get("pull", {}).items():
            s[k] = tuple(a + pull * b for a, b in zip(s[k], v)) if isinstance(v, tuple) else s.get(k, 0) + pull * v
    pose = {k: v.copy() for k, v in IDLE.items()}
    feet = {k: base.world(pose)[LEG[k][2]].copy() for k in "LR"}
    g = lambda k, d=0.0: s.get(k, d) * amt
    pose["Bip01"][3, :3] += np.array([g("side"), g("up"), -g("step")]) @ np.linalg.inv(base.world(pose)["Dummy01"][:3, :3])
    for bone, key in (("Bip01_Spine", "spine"), ("Bip01_Spine1", "spine1"), ("Bip01_Neck", "neck"), ("Bip01_Head", "head")):
        lean, yaw, roll = (np.array(s.get(key, (0, 0, 0))) * (headamt if key in ("neck", "head") else amt))
        if key == "spine": roll += sway
        # +lean bends forward (-z), +yaw turns to the own right (-x), +roll tips to the own right
        turn(pose, bone, rot((1, 0, 0), -lean) @ rot((0, 1, 0), -yaw) @ rot((0, 0, 1), roll))
    for k in "LR":
        f = feet[k]; on, up = steps[k] if steps else (amt, 0.0); rise = s.get("tip", 0) * amt + 420 * up
        stp = s.get("foot" + k, 0) * on; lift = g("toes") + up
        t = f[3, :3] + np.array([0, lift, -stp]); reach(pose, LEG[k], t, (0, 0.15, -1))
        w = base.world(pose); b = LEG[k][2]; m = w[b].copy(); m[:3, :3] = f[:3, :3] @ rot((1, 0, 0), -rise)
        pose[b] = m @ np.linalg.inv(w[base.parent[b]])
    w0 = base.world(pose)
    for k in "LR":
        if "hand" + k not in s: continue
        a = arms[k] if isinstance(arms, dict) else arms
        here = w0[ARM[k][2]][3, :3]; there = np.array(s["hand" + k]); mid = np.array(s.get("via" + k, (here + there) / 2))
        t = (1 - a) ** 2 * here + 2 * a * (1 - a) * mid + a * a * there
        elbow0 = w0[ARM[k][1]][3, :3] - (w0[ARM[k][0]][3, :3] + here) / 2; elbow0 = elbow0 / np.linalg.norm(elbow0)
        pole = np.array(s["elbow" + k], float); pole /= np.linalg.norm(pole)
        reach(pose, ARM[k], t, elbow0 * (1 - a) + pole * a)
        if "palm" + k in s:                                  # fingers' direction in the end
            w = base.world(pose); h = ARM[k][2]; f = base.world(pose)["Bip01_%s_Finger1" % k][3, :3] - w[h][3, :3]
            r = between(f, np.array(s["palm" + k], float)); q = x.slerp(np.array([1.0, 0, 0, 0]), x.m2q(r.T), a)
            turn(pose, h, x.q2m(q).T)
    return pose


def partner(v):
    return np.array([-v[..., 0], v[..., 1], -D - v[..., 2]]).T if v.ndim > 1 else np.array([-v[0], v[1], -D - v[2]])


def draw(va, vb, view, size=360, zoom=300):
    faces = MESH[1]; im = Image.new("RGB", (size, size), (225, 220, 212)); dr = ImageDraw.Draw(im)
    if view == "side": R = np.array([[0, 0, -1], [0, 1, 0], [1, 0, 0]], float)
    elif view == "side2": R = np.array([[0, 0, 1], [0, 1, 0], [-1, 0, 0]], float)
    elif view == "top": R = np.array([[0, 0, -1], [1, 0, 0], [0, 1, 0]], float)
    else:
        # the game's camera: 30 degrees down; the pair stands along the screen's width as in the footage
        a = np.radians(30); R = np.array([[1, 0, 0], [0, np.cos(a), -np.sin(a)], [0, np.sin(a), np.cos(a)]]) @ np.array([[0, 0, -1], [0, 1, 0], [1, 0, 0]], float)
    tris = []
    for v, col in ((va, (90, 120, 190)), (vb, (200, 120, 90))):
        p = (v - np.array([0, 0.5, -D / 2])) @ R.T
        for f in faces:
            q = p[f]; n = np.cross(q[1] - q[0], q[2] - q[0]); n = n / (np.linalg.norm(n) + 1e-9)
            tris.append((q[:, 2].mean(), q, 0.45 + 0.55 * abs(n @ np.array([0.3, 0.5, 0.8])), col))
    for _, q, l, col in sorted(tris, key=lambda t: t[0]):
        dr.polygon([(size / 2 + a[0] * zoom, size / 2 - a[1] * zoom) for a in q], fill=tuple(int(c * min(1, l)) for c in col))
    return im


def show(a, b, amts, path, views=("side", "side2", "top", "game"), **kw):
    size = kw.get("size", 360); sheet = Image.new("RGB", (size * len(amts), size * len(views)))
    for i, t in enumerate(amts):
        va = x.skin(MESH, base.world(build(a, t))); vb = partner(x.skin(MESH, base.world(build(b, t))))
        for j, vw in enumerate(views): sheet.paste(draw(va, vb, vw, **kw), (i * size, j * size))
    sheet.save(path)


# Points are in the role's own space: the partner's torso is centred about z = -D + step.
HUG = dict(step=0.142, footL=0.09, footR=0.165, spine=(1, 0, 0), spine1=(4, 0, 4), neck=(4, 0, 6), head=(4, 12, 10), side=-0.014,
           handR=(0.03, 0.725, -0.385), viaR=(-0.24, 0.80, -0.30), elbowR=(-1, 0.25, 0), palmR=(1, -0.35, 0.45),
           handL=(-0.035, 0.60, -0.395), viaL=(0.24, 0.62, -0.28), elbowL=(1, -0.35, 0), palmL=(-1, 0.1, 0.45))
# The kiss, told apart from the hug by where the arms go: he reaches low round the small of her back and draws her in
# ("pull": her hips come to him, her back arches a little, her heels lift); she has one hand on his cheek, the other
# over his shoulder. Heads tipped each to the own right, mouths meeting half way. Each hand has its own time (HANDS).
KISS_HIM = dict(step=0.115, footL=0.06, footR=0.14, up=0.0, spine=(3, 0, 0), spine1=(3, 0, 0), neck=(2, 0, 4), head=(0, 0, 16),
                handL=(0.100, 0.545, -0.300), viaL=(0.175, 0.50, -0.17), elbowL=(1, -0.55, 0.25), palmL=(-0.80, 0.05, -0.60),
                handR=(-0.100, 0.600, -0.305), viaR=(-0.180, 0.52, -0.17), elbowR=(-1, -0.40, 0.25), palmR=(0.80, 0.12, -0.60),
                pull=dict(step=0.028, handL=(-0.008, 0.004, 0.032), handR=(0.008, 0.004, 0.032), spine=(-3, 0, 0), neck=(2, 0, 0)))
KISS_HER = dict(step=0.080, footL=0.06, footR=0.10, up=0.004, toes=0.004, tip=5, spine=(2, 0, 0), spine1=(3, 0, 0), neck=(3, 0, 4), head=(0, 0, 16),
                handR=(-0.066, 0.795, -0.200), viaR=(-0.12, 0.60, -0.16), elbowR=(-0.50, -1, 0.1), palmR=(0.10, 0.90, -0.40),
                handL=(0.078, 0.795, -0.270), viaL=(0.15, 0.66, -0.19), elbowL=(1, -0.35, 0.05), palmL=(-0.60, -0.20, -0.75),
                pull=dict(step=0.072, up=0.008, toes=0.018, tip=19, spine=(-7, 0, 0), spine1=(-1, 0, 0), neck=(4, 0, 0), handR=(0.004, 0.0, 0.014), handL=(-0.006, 0.0, 0.010)))
# (starts, takes, starts back this long before the end, takes) in seconds, for each hand.
HANDS = {"LLMNPC_KissHim": {"R": (0.30, 0.95, 1.05, 0.85), "L": (0.45, 0.95, 0.95, 0.80)},
         "LLMNPC_KissHer": {"R": (0.75, 0.90, 0.85, 0.80), "L": (0.50, 1.00, 1.15, 0.90)}}
PULL = (1.45, 0.75, 1.55, 0.70)                             # after his hands are there; let go before they step back


def smooth(t): t = min(1.0, max(0.0, t)); return t * t * t * (t * (6 * t - 15) + 10)


def span(sec, n, times):
    a, into, back, out = times
    return smooth((sec - a) / into) * (1 - smooth((sec - (n - back)) / out))


def ease(t): t = min(1.0, max(0.0, t)); return t * t * (3 - 2 * t)


def moment(sec, length, into, out, delay=0.0, early=0.0):
    """How far into the pose at this second: in over into (after delay), out over out (ending early before the end)."""
    return min(ease((sec - delay) / into), ease((length - early - sec) / out))


# name: settings, seconds, sway in degrees (sign: the partner sways the same way in the world), head later than the body
CLIPS = {"LLMNPC_Hug": (HUG, 5.0, 1.6, 0.0), "LLMNPC_HugBack": (HUG, 5.0, -1.6, 0.0),
         "LLMNPC_KissHim": (KISS_HIM, 6.0, 0.7, 0.45), "LLMNPC_KissHer": (KISS_HER, 6.0, -0.7, 0.45)}


def at(name, sec):
    s, n, sway, late = CLIPS[name]
    body = moment(sec, n, 1.1, 1.1); arms = moment(sec, n, 1.15, 1.05); head = moment(sec, n, 1.1, 0.9, late, late + 0.1)
    if name in HANDS:
        arms = {k: span(sec, n, HANDS[name][k]) for k in "LR"}
        head = span(sec, n, (0.75, 1.0, 1.35, 0.8))
    pull = span(sec, n, PULL) if "pull" in s else 0.0
    return build(s, body, arms, head, sway * np.sin(2 * np.pi * (sec - 1.1) / 2.8) * body, {k: foot(k, sec, n) for k in "LR"}, pull)


# Real steps, one foot at a time: (first second, last second) in the air, in; and the same counted back from the end, out.
# A foot on the ground does not move, the other one carries the step.
STEPS = {"R": ((0.05, 0.55), (0.50, 0.02)), "L": ((0.55, 1.00), (1.00, 0.50))}
LIFT = 0.035


def foot(k, sec, n):
    (a, b), (c, d) = STEPS[k]
    into, out = (sec - a) / (b - a), (sec - (n - c)) / (c - d)
    p = into if sec < n / 2 else out; p = min(1.0, max(0.0, p))
    return (ease(p) if sec < n / 2 else 1 - ease(p)), LIFT * np.sin(np.pi * p) ** 1.0 * (0 < p < 1)


SPECK = """ Mesh Body {
  3;
  0.000000;0.000000;0.000000;,
  0.001000;0.000000;0.000000;,
  0.000000;0.001000;0.000000;;
  1;
  3;0,1,2;;

  MeshNormals {
   1;
   0.000000;0.000000;1.000000;;
   1;
   3;0,0,0;;
  }

  MeshMaterialList {
   1;
   1;
   0;

   Material {
    0.500000;0.500000;0.500000;1.000000;;
    0.000000;
    0.000000;0.000000;0.000000;;
    0.000000;0.000000;0.000000;;
   }
  }

  XSkinMeshHeader {
   1;
   1;
   1;
  }

  SkinWeights {
   "Bip01_Pelvis";
   3;
   0,
   1,
   2;
   1.000000,
   1.000000,
   1.000000;
   1.000000,0.000000,0.000000,0.000000,0.000000,1.000000,0.000000,0.000000,0.000000,0.000000,1.000000,0.000000,0.000000,0.000000,0.000000,1.000000;;
  }
 }
"""


def write(name):
    n = CLIPS[name][1]; fps = 30; count = int(n * fps) + 1; step = base.tps // fps
    poses = [at(name, i / fps) for i in range(count)]; text = base.text
    a, b = text.index(" Mesh Body {"), text.index("\nAnimTicksPerSecond", text.index(" Mesh Body {"))
    text = text[:a] + SPECK + "}\n" + text[b:]             # the game's body mesh is not ours to ship; a clip without any mesh fails to load
    i = text.rindex("AnimationSet ")
    out = [text[:i], "AnimationSet %s {\n" % name]; row = lambda k, v, e: "   %d;%d;%s;;%s" % (k * step, len(v), ",".join("%.6f" % a for a in v), e)
    for b in base.anim:
        S, R, T = [], [], []
        for p in poses:
            m = p[b]; sc = np.linalg.norm(m[:3, :3], axis=1); q = x.m2q(m[:3, :3] / sc[:, None])
            if R and q @ R[-1] < 0: q = -q
            S.append(sc); R.append(q); T.append(m[3, :3])
        out.append("\n Animation {\n\n  {%s}\n" % b)
        for tag, kind, vals in (("S", 1, S), ("R", 0, R), ("T", 2, T)):
            if np.abs(np.array(vals) - vals[0]).max() < 1e-6: ks = [0, count - 1]
            else: ks = range(count)
            ks = list(ks); out.append("\n  AnimationKey %s {\n   %d;\n   %d;\n" % (tag, kind, len(ks)))
            out.append("\n".join(row(k, vals[k], ";" if k == ks[-1] else ",") for k in ks) + "\n  }\n")
        out.append(" }\n")
    out.append("}\n"); OUT.mkdir(parents=True, exist_ok=True); f = OUT / (name + ".X"); f.write_text("".join(out), encoding="latin1", newline="\n")
    c = x.Clip(f); a = x.skin(MESH, c.world(c.pose(c.end / 2))); b = x.skin(MESH, base.world(poses[(count - 1) // 2]))
    print(name, f.stat().st_size // 1024, "KB; read back, largest difference", float(np.abs(a - b).max()))


if __name__ == "__main__":
    if sys.argv[1] == "write":
        for k in CLIPS: write(k)
        for name in CLIPS:                                   # a foot on the ground must not slide
            worst = 0.0
            for k in "LR":
                was = None
                for i in range(int(CLIPS[name][1] * 30) + 1):
                    p = base.world(at(name, i / 30))[LEG[k][2]][3, :3]; air = foot(k, i / 30, CLIPS[name][1])[1] > 0
                    if was is not None and not air and not was[1]: worst = max(worst, abs(p[2] - was[0][2]) * 1.5)
                    was = (p, air)
            print(name, "most a standing foot moves in a frame: %.4f tiles" % worst)
    else:
        S = sys.argv[2] if len(sys.argv) > 2 else "."
        for a, b, f in (("LLMNPC_Hug", "LLMNPC_HugBack", "hug"), ("LLMNPC_KissHim", "LLMNPC_KissHer", "kiss")):
            times = (0, 0.2, 0.35, 0.5, 0.65, 0.8, 1.0, 2.5, CLIPS[a][1] - 0.75, CLIPS[a][1] - 0.25); sheet = Image.new("RGB", (240 * len(times), 480))
            for i, t in enumerate(times):
                va = x.skin(MESH, base.world(at(a, t))); vb = partner(x.skin(MESH, base.world(at(b, t))))
                for j, vw in enumerate(("game", "side2")): sheet.paste(draw(va, vb, vw, 240, 215), (i * 240, j * 240))
            sheet.save(S + "/" + f + "_time.png")
        times = (0.5, 0.8, 1.1, 1.4, 1.8, 2.4, 3.2, 4.4, 4.8, 5.1, 5.5); sheet = Image.new("RGB", (330 * len(times), 990))
        for i, t in enumerate(times):
            va = x.skin(MESH, base.world(at("LLMNPC_KissHim", t))); vb = partner(x.skin(MESH, base.world(at("LLMNPC_KissHer", t))))
            for j, vw in enumerate(("game", "side2", "top")): sheet.paste(draw(va, vb, vw, 330, 310), (i * 330, j * 330))
        sheet.save(S + "/kiss_big.png")
