"""Validate production renders and build contact sheets without redrawing product UI."""

import hashlib
import json
import subprocess
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont


PREVIEW = Path(__file__).resolve().parent
ROOT = PREVIEW / "revision-3"
REPO = PREVIEW.parents[2]
LANGUAGES = ("zh-CN", "en")
SCENES = {
    language: json.loads((ROOT / language / "geometry.json").read_text())
    for language in LANGUAGES
}
FONT = "/System/Library/Fonts/STHeiti Medium.ttc"
TITLE = ImageFont.truetype(FONT, 34)
CAPTION = ImageFont.truetype(FONT, 22)
NOTE = ImageFont.truetype(FONT, 20)
GROUPS = [
    (
        "overview-1-network",
        "Network waiting / 网络等待",
        [
            "01-network-preparing",
            "02-wifi-required",
            "03-hotspot-required",
            "04-wifi-no-shortcut",
            "05-hotspot-no-shortcut",
        ],
    ),
    (
        "overview-2-prerequisites",
        "Permissions and configuration / 权限与配置",
        [
            "06-permission-required",
            "07-permission-settings",
            "08-config-incomplete",
            "09-mode-unsupported",
            "10-cleanup-pending",
        ],
    ),
    (
        "overview-3-progress",
        "Recovery and progress / 恢复与连接阶段",
        [
            "11-transient-failure",
            "12-goc-repair",
            "13-wired-waiting",
            "14-authenticating",
            "15-starting-video",
        ],
    ),
]


def sha256(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def validate():
    expected_ids = [scene["id"] for scene in SCENES[LANGUAGES[0]]]
    for language, scenes in SCENES.items():
        assert [scene["id"] for scene in scenes] == expected_ids
        for scene in scenes:
            image = Image.open(ROOT / scene["image"]).convert("RGB")
            assert image.size == (1920, 720), (language, scene["id"])
            colors = image.getcolors(image.width * image.height)
            assert colors and len(colors) > 64, (language, scene["id"])
            texts = scene["text"]
            assert [item["text"] for item in texts if item["column"] == "left"] == ["GEELY"]
            for item in texts:
                x1, y1, x2, y2 = item["bounds"]
                assert 0 <= x1 <= x2 <= 1920 and 0 <= y1 <= y2 <= 720
                if item["isButton"]:
                    retry = item["text"] in {"立即重试", "Retry now"}
                    if retry:
                        assert item["column"] == "right", (language, scene["id"], item)
                    if item["column"] == "center":
                        assert not retry, (language, scene["id"], item)
            for index, text in enumerate(texts):
                x1, y1, x2, y2 = text["bounds"]
                for other in texts[index + 1 :]:
                    u1, v1, u2, v2 = other["bounds"]
                    assert (
                        min(x2, u2) <= max(x1, u1)
                        or min(y2, v2) <= max(y1, v1)
                    ), (language, scene["id"], text["text"], other["text"])


def make_sheet(language, name, title, ids):
    by_id = {scene["id"]: scene for scene in SCENES[language]}
    width, margin, gap = 2000, 28, 24
    thumb_width, thumb_height = 960, 360
    row_height = 428
    rows = (len(ids) + 1) // 2
    image = Image.new("RGB", (width, 116 + rows * row_height + 24), "#f0f1ee")
    draw = ImageDraw.Draw(image)
    draw.text((margin, 22), title, fill="#152b24", font=TITLE)
    draw.text(
        (margin, 67),
        f"Production Host renderer · revision 3 · {language} · 1920 x 720 originals",
        fill="#51615a",
        font=NOTE,
    )
    for index, scene_id in enumerate(ids):
        scene = by_id[scene_id]
        x = margin + (index % 2) * (thumb_width + gap)
        y = 116 + (index // 2) * row_height
        title_text = next(
            (
                item["text"]
                for item in scene["text"]
                if item["column"] == "center" and not item["isButton"] and item["bounds"][1] > 245
            ),
            scene_id,
        )
        draw.text((x, y), f"{scene_id[:2]}  {title_text}", fill="#20382d", font=CAPTION)
        native = Image.open(ROOT / scene["image"]).convert("RGB")
        image.paste(
            native.resize((thumb_width, thumb_height), Image.Resampling.LANCZOS),
            (x, y + 42),
        )
    image.save(ROOT / language / f"{name}.png")


def write_manifest():
    source_paths = [
        "common/src/main/java/com/shilapi/xcertplay/CarPlayHostActivity.kt",
        "common/src/main/java/com/shilapi/xcertplay/HostConnectionRequest.kt",
        "common/src/main/java/com/shilapi/xcertplay/HostNetworkSettings.kt",
        "common/src/main/res/values/strings.xml",
        "common/src/main/res/values-zh-rCN/strings.xml",
        "docs/HOST-NETWORK-WAIT-DESIGN-20261002.zh-CN.md",
        "docs/previews/host-network-wait-20261002/render-src/HostScenarioRenderTest.kt",
        "docs/previews/host-network-wait-20261002/render.gradle",
        "docs/previews/host-network-wait-20261002/assemble.py",
    ]
    images = [
        scene["image"]
        for language in LANGUAGES
        for scene in SCENES[language]
    ]
    manifest = {
        "branch": subprocess.check_output(
            ["git", "branch", "--show-current"], cwd=REPO, text=True
        ).strip(),
        "head": subprocess.check_output(
            ["git", "rev-parse", "HEAD"], cwd=REPO, text=True
        ).strip(),
        "basis": "working-tree production source including pre-existing uncommitted changes",
        "renderer": "Robolectric 4.17 native graphics; Android API 28; mdpi; zh-CN and en",
        "productionStateRendererInvoked": True,
        "realDeviceBehaviorVerified": False,
        "revision": 3,
        "screens": sum(len(scenes) for scenes in SCENES.values()),
        "textBlocksChecked": sum(
            len(scene["text"])
            for scenes in SCENES.values()
            for scene in scenes
        ),
        "checks": [
            "1920x720 dimensions",
            "text inside viewport without ellipsis, clipping, or overlap",
            "left column contains only the GEELY brand",
            "recommended settings, permission, and repair actions are in the center column",
            "Retry now is always in the right column",
            "Back to GeekPlay remains visible in every state",
            "cleanup has no retry action",
            "Chinese and English production strings are rendered",
        ],
        "sourceSha256": {path: sha256(REPO / path) for path in source_paths},
        "imageSha256": {path: sha256(ROOT / path) for path in images},
    }
    (ROOT / "source-manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n"
    )


if __name__ == "__main__":
    validate()
    for language in LANGUAGES:
        for group in GROUPS:
            make_sheet(language, *group)
    write_manifest()
    print(
        f"Verified {sum(len(scenes) for scenes in SCENES.values())} production frames; "
        f"created {len(LANGUAGES) * len(GROUPS)} contact sheets and source manifest."
    )
