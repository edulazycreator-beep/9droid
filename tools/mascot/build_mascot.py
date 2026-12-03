"""Membuat model 3D maskot 9droid (droid.glb) dengan bagian-bagian bernama.

Bagian yang dianimasikan aplikasi (lewat nama node):
  face            : induk seluruh kepala (miring, memantul, melompat)
  antenna         : antena berbentuk 9 (bergoyang; pivot di pangkal)
  led             : lampu di dalam lingkaran antena (berdenyut)
  eyes_<ekspresi> : happy, dot, focus, ask, sad, angry, sleep, wink, x, shy
  tears, blush    : air mata & pipi merona
Jalankan: python3 tools/mascot/build_mascot.py app/src/main/assets/mascot/droid.glb
"""
import sys
import numpy as np
import trimesh
from shapely.geometry import Point

S = 1 / 160.0  # 1 unit = 160 px pada desain ikon 512 px


def mat(color, rough=0.4, metal=0.0, emissive=0.0):
    rgba = [int(color[i:i + 2], 16) / 255 for i in (1, 3, 5)] + [1.0]
    return trimesh.visual.material.PBRMaterial(
        baseColorFactor=rgba, metallicFactor=metal, roughnessFactor=rough,
        emissiveFactor=[c * emissive for c in rgba[:3]])


def paint(mesh, material):
    mesh.visual = trimesh.visual.TextureVisuals(material=material)
    return mesh


def pill(width, height, depth, sections=48):
    """Kapsul horizontal (ujung bulat) dengan ketebalan [depth]."""
    r = height / 2
    m = trimesh.creation.capsule(height=max(width - height, 1e-3), radius=r, count=[sections, sections])
    m.apply_transform(trimesh.transformations.rotation_matrix(np.pi / 2, [0, 1, 0]))  # sumbu panjang → X
    m.apply_scale([1, 1, depth / height])
    return m


def tube(points, radius, sections=24):
    """Tabung bulat mengikuti lintasan titik (untuk garis mata, antena)."""
    pts = np.asarray(points, dtype=float)
    circle = Point(0, 0).buffer(radius, resolution=sections // 4)
    m = trimesh.creation.sweep_polygon(circle, pts, cap=True)
    caps = [trimesh.creation.icosphere(subdivisions=2, radius=radius).apply_translation(p) for p in (pts[0], pts[-1])]
    return trimesh.util.concatenate([m] + caps)


def arc(cx, cy, w, lift, z, n=24):
    """Lengkung kuadratik (seperti Q pada SVG): lift>0 = melengkung ke atas (senyum mata)."""
    t = np.linspace(0, 1, n)
    x0, x2 = cx - w / 2, cx + w / 2
    x = (1 - t) ** 2 * x0 + 2 * (1 - t) * t * cx + t ** 2 * x2
    y = (1 - t) ** 2 * cy + 2 * (1 - t) * t * (cy + lift) + t ** 2 * cy
    return np.column_stack([x, y, np.full(n, z)])


def line(a, b, z, n=8):
    t = np.linspace(0, 1, n)[:, None]
    return np.column_stack([(1 - t) * np.array(a) + t * np.array(b), np.full(n, z)])


def flat_disc(r, thick, cx, cy, z, sx=1.0, sy=1.0):
    d = trimesh.creation.cylinder(radius=r, height=thick, sections=40)
    d.apply_transform(trimesh.transformations.rotation_matrix(np.pi / 2, [1, 0, 0]))
    d.apply_scale([sx, sy, 1])
    d.apply_translation([cx, cy, z])
    return d


def build(out):
    scene = trimesh.Scene()
    BLACK, HEAD, RED, WHITE = "#121216", "#2A2A32", "#E5383B", "#FAF8F9"
    m_head = mat(HEAD, rough=0.32, metal=0.15)
    m_red = mat(RED, rough=0.28, emissive=0.12)
    m_eye = mat(WHITE, rough=0.2, emissive=0.9)
    m_led = mat(WHITE, rough=0.1, emissive=1.4)
    m_tear = mat("#7FB3FF", rough=0.05, emissive=0.35)
    m_blush = mat("#FF8A8F", rough=0.6, emissive=0.2)

    head_w, head_h, head_d = 328 * S, 196 * S, 1.30
    vis_w, vis_h = 248 * S, 82 * S
    face_z = head_d / 2  # permukaan depan kepala (di garis tengah)
    k = head_d / head_h  # pipih depan-belakang kepala
    surf = lambda y: np.sqrt(max((head_h / 2) ** 2 - y ** 2, 0)) * k  # z permukaan kepala pada ketinggian y
    vis_cz = face_z - 0.04  # pusat visor
    vis_front = vis_cz + 0.30 / 2  # permukaan depan visor
    eye_z = vis_front + 0.01  # mata setengah terbenam di visor

    # Simpul induk "face" (titik pusat kepala) — semua bagian menempel padanya.
    scene.graph.update(frame_from="world", frame_to="face", matrix=np.eye(4))

    def add(name, mesh, material, translate=(0, 0, 0), parent="face"):
        paint(mesh, material)
        T = trimesh.transformations.translation_matrix(translate)
        scene.add_geometry(mesh, node_name=name, geom_name=name, transform=T, parent_node_name=parent)

    add("head", pill(head_w, head_h, head_d), m_head)
    visor = pill(vis_w, vis_h, 0.30)
    add("visor", visor, m_red, (0, -0.06, vis_cz))

    # Antena berbentuk 9: pivot di pangkal (atas kepala).
    base = np.array([0.0, head_h / 2 - 0.03, 0.0])
    ring_c = np.array([0.0, 0.53, 0.0])  # relatif terhadap pangkal (proporsi sama dengan ikon)
    ring_r, tr = 30 * S, 10.5 * S
    ring = trimesh.creation.torus(major_radius=ring_r, minor_radius=tr, major_sections=48, minor_sections=18)
    ring.apply_translation(ring_c)  # torus trimesh sudah tegak (bidang XY) menghadap kamera
    t = np.linspace(0, 1, 28)
    p0 = ring_c + [ring_r, 0, 0]
    p1 = ring_c + [ring_r, -0.30, 0]
    p2 = np.array([0, 0.23, 0])
    p3 = np.array([0, 0.0, 0])
    bez = ((1 - t) ** 3)[:, None] * p0 + (3 * (1 - t) ** 2 * t)[:, None] * p1 + (3 * (1 - t) * t ** 2)[:, None] * p2 + (t ** 3)[:, None] * p3
    tail = tube(bez, tr)
    add("antenna", trimesh.util.concatenate([ring, tail]), m_red, base)
    led = trimesh.creation.icosphere(subdivisions=3, radius=0.09)
    # LED menempel pada antena (ikut bergoyang): induknya node "antenna".
    paint(led, m_led)
    scene.add_geometry(led, node_name="led", geom_name="led",
                       transform=trimesh.transformations.translation_matrix(ring_c), parent_node_name="antenna")

    # Mata: setiap ekspresi = satu node (aplikasi menampilkan satu dan menyembunyikan lainnya).
    ex, ey = 52 * S, -0.06 - 2 * S  # posisi mata relatif pusat visor
    er = 8 * S  # tebal garis mata
    def eyes(name, meshes):
        add("eyes_" + name, trimesh.util.concatenate(meshes), m_eye, (0, 0, 0))

    L, R = -ex, ex
    eyes("happy", [tube(arc(L, ey - 0.05, 44 * S, 0.17, eye_z), er), tube(arc(R, ey - 0.05, 44 * S, 0.17, eye_z), er)])
    dot = lambda x, r: trimesh.creation.icosphere(subdivisions=3, radius=r).apply_scale([1, 1, 0.45]).apply_translation([x, ey, eye_z])
    eyes("dot", [dot(L + 0.06, 15 * S), dot(R + 0.06, 15 * S)])
    eyes("focus", [tube(line((L - 0.12, ey), (L + 0.12, ey), eye_z), er), tube(line((R - 0.12, ey), (R + 0.12, ey), eye_z), er)])
    eyes("ask", [dot(L, 18 * S), dot(R, 11 * S)])
    eyes("sad", [tube(arc(L, ey + 0.06, 44 * S, -0.15, eye_z), er), tube(arc(R, ey + 0.06, 44 * S, -0.15, eye_z), er)])
    eyes("angry", [tube(line((L - 0.14, ey + 0.10), (L + 0.14, ey - 0.02), eye_z), er),
                   tube(line((R + 0.14, ey + 0.10), (R - 0.14, ey - 0.02), eye_z), er),
                   dot(L + 0.02, 8 * S).apply_translation([0, -0.07, 0]), dot(R - 0.02, 8 * S).apply_translation([0, -0.07, 0])])
    eyes("sleep", [tube(line((L - 0.12, ey - 0.03), (L + 0.12, ey - 0.03), eye_z), er * 0.8),
                   tube(line((R - 0.12, ey - 0.03), (R + 0.12, ey - 0.03), eye_z), er * 0.8)])
    eyes("wink", [tube(arc(L, ey - 0.05, 44 * S, 0.17, eye_z), er), tube(line((R - 0.12, ey), (R + 0.12, ey), eye_z), er)])
    xs = lambda c: [tube(line((c - 0.1, ey - 0.1), (c + 0.1, ey + 0.1), eye_z), er * 0.8),
                    tube(line((c - 0.1, ey + 0.1), (c + 0.1, ey - 0.1), eye_z), er * 0.8)]
    eyes("x", xs(L) + xs(R))
    eyes("shy", [tube(arc(L, ey - 0.03, 38 * S, 0.12, eye_z), er * 0.9), tube(arc(R, ey - 0.03, 38 * S, 0.12, eye_z), er * 0.9)])

    tear = lambda x: trimesh.creation.icosphere(subdivisions=3, radius=0.07).apply_scale([0.8, 1.35, 0.5]).apply_translation([x, -0.42, surf(-0.42) + 0.04])
    add("tears", trimesh.util.concatenate([tear(L), tear(R)]), m_tear)
    add("blush", trimesh.util.concatenate([
        flat_disc(0.12, 0.03, -0.62, -0.44, surf(-0.44) + 0.02, 1, 0.55),
        flat_disc(0.12, 0.03, 0.62, -0.44, surf(-0.44) + 0.02, 1, 0.55)]), m_blush)

    scene.export(out)
    print("ditulis", out, "· node:", sorted(scene.graph.nodes_geometry))


if __name__ == "__main__":
    build(sys.argv[1] if len(sys.argv) > 1 else "droid.glb")
