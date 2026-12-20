"""Convert a gallery RGBA/framesNs pair to a reviewable MP4. Offline; requires an existing ffmpeg."""
import argparse
import bisect
import json
import os
from pathlib import Path
import shutil
import statistics
import subprocess
import tempfile


def encode(metadata: Path, destination: Path, fps: int, ffmpeg: str) -> None:
    info = json.loads(metadata.read_text(encoding="utf-8"))
    w, h, times = info["width"], info["height"], info["framesNs"]
    if not (isinstance(w, int) and isinstance(h, int) and w > 0 and h > 0
            and isinstance(times, list) and times and all(isinstance(t, int) for t in times)):
        raise ValueError("Missing frame size or recorded timestamps")
    if any(a >= b for a, b in zip(times, times[1:])):
        raise ValueError("Frame timestamps must be strictly increasing")
    raw = metadata.with_suffix(".rgba")
    stride = w * h * 4
    if raw.stat().st_size != len(times) * stride:
        raise ValueError("RGBA size does not match the timestamp count and framebuffer dimensions")
    if destination.suffix.lower() != ".mp4" or destination.exists():
        raise ValueError("Output must be a new .mp4 file")
    if not destination.parent.is_dir():
        raise ValueError("Output directory does not exist")
    executable = shutil.which(ffmpeg)
    if not executable:
        raise ValueError("Pass --ffmpeg pointing to an existing FFmpeg with libx264")
    # Hold each recorded frame until the next timestamp; never speed through a render stall.
    period = int(statistics.median(b-a for a, b in zip(times, times[1:]))) if len(times) > 1 else 10**9 // fps
    duration = times[-1] - times[0] + max(1, period)
    count = (duration * fps + 10**9 - 1) // 10**9
    # Encode to a private temp folder on the same volume, and publish only a complete MP4.
    with tempfile.TemporaryDirectory(prefix=".iso-film-", dir=destination.parent) as workspace:
        temp = Path(workspace) / "result.mp4"
        args = [executable, "-hide_banner", "-loglevel", "error", "-nostats", "-nostdin",
                "-f", "rawvideo", "-pixel_format", "rgba", "-video_size", f"{w}x{h}",
                "-framerate", str(fps), "-i", "pipe:0", "-an",
                "-vf", "vflip,pad=ceil(iw/2)*2:ceil(ih/2)*2,format=yuv420p",
                "-c:v", "libx264", "-crf", "17", "-movflags", "+faststart", "-n", str(temp)]
        with raw.open("rb") as pixels, subprocess.Popen(args, stdin=subprocess.PIPE) as encoder:
            previous, data = -1, b""
            try:
                for tick in range(count):
                    when = times[0] + tick * 10**9 // fps
                    source = bisect.bisect_right(times, when) - 1
                    if source != previous:
                        pixels.seek(source * stride)
                        data = pixels.read(stride)
                        if len(data) != stride:
                            raise ValueError("Incomplete recorded frame")
                        previous = source
                    encoder.stdin.write(data)
                encoder.stdin.close()
                if encoder.wait() != 0:
                    raise RuntimeError("FFmpeg did not produce a reviewable clip")
            except BaseException:
                encoder.kill()
                raise
        # A hard link publishes atomically without clobbering a concurrent review export.
        try:
            os.link(temp, destination)
        except FileExistsError:
            raise
        except OSError:
            with temp.open("rb") as source, destination.open("xb") as output:
                shutil.copyfileobj(source, output)
    print(f"{destination}: {len(times)} recorded frames, {count} review frames at {fps} fps")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("metadata", type=Path, help="iso-hatch-batch.json next to the matching .rgba")
    parser.add_argument("destination", type=Path, help="new destination MP4")
    parser.add_argument("--ffmpeg", default="ffmpeg", help="already installed FFmpeg executable")
    parser.add_argument("--fps", type=int, choices=range(1, 121), default=36, metavar="1..120")
    args = parser.parse_args()
    encode(args.metadata, args.destination, args.fps, args.ffmpeg)
