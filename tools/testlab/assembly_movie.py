"""Isolated OpenAL wave capture, render-clock synchronization and MP4 delivery for GTMB Testlab."""

import argparse
import array
import csv
import ctypes
import json
import math
import os
from pathlib import Path
import struct
import subprocess
import time


def export_model(materials_dir, destination):
    """Export native blocks from the exact approved workbench source, including three selected steam hatches."""
    import gzip
    import hashlib

    path = materials_dir / 'review/critical-singularity-compressor-dev10.json.gz'
    source_bytes = gzip.decompress(path.read_bytes())
    digest = hashlib.sha256(source_bytes).hexdigest()
    if digest != 'ab86db6afd5499fb0f31dba1301023e60efe6663ab5b069c30ed4711ecd3a631':
        raise ValueError('Workbench dev10 source digest differs from the approved design')
    source = json.loads(source_bytes)
    materials = {v['id']: v for v in json.loads((materials_dir / 'materials.json').read_bytes())}
    variant = next(v for v in source['variants'] if v['facing'] == 'south')
    cells = {tuple(v[:3]): v[3] for v in variant['cells']}
    for slot in variant['slots']:
        value = source['defaults']['hatches'].get(slot['id'])
        if value:
            options = source['slotOptions'][slot['optionSet']]
            cells[tuple(slot['coord'])] = next(o['materialId'] for o in options if o['value'] == value)
    palette = sorted(set(cells.values()))
    if len(cells) != 4612 or len(palette) != 16:
        raise ValueError('Incorrect approved dev10 block or native material count')
    result = dict(
        structure=source['id'],
        sourceSHA256=digest,
        facing='south',
        anchor=variant['anchor'],
        size=variant['size'],
        palette=[materials[m]['native'] for m in palette],
        cells=[[*pos, palette.index(m)] for pos, m in cells.items()],
    )
    destination.write_bytes(gzip.compress(json.dumps(result, separators=(',', ':')).encode(), mtime=0))


def wave_environment(directory):
    folder = directory.resolve()
    wave_file = folder / 'openal-mix.wav'
    if wave_file.exists():
        raise ValueError('Refusing to overwrite an earlier mixer run')
    config = folder / 'alsoft.ini'
    config.write_text(
        '[general]\nsample-type=int16\nchannels=stereo\nfrequency=48000\n'
        '[wave]\nfile=' + wave_file.as_posix() + '\n',
        encoding='utf-8',
    )
    return dict(
        os.environ,
        ALSOFT_CONF=str(config),
        ALSOFT_DRIVERS='wave',
        ALSOFT_LOGLEVEL='3',
        ALSOFT_LOGFILE=str(folder / 'openal.log'),
    )


def preflight(dll, destination):
    # This is a separate diagnostic process. Its waveform is never used by movie().
    os.environ.update(wave_environment(destination))
    lib = ctypes.CDLL(str(dll.resolve()))
    ptr, u, i = ctypes.c_void_p, ctypes.c_uint, ctypes.c_int

    def bind(name, result, *types):
        function = getattr(lib, name)
        function.restype, function.argtypes = result, list(types)
        return function

    dev = bind('alcOpenDevice', ptr, ctypes.c_char_p)(None)
    if not dev:
        raise RuntimeError('Wave writer could not open')
    ctx = bind('alcCreateContext', ptr, ptr, ptr)(dev, None)
    current = bind('alcMakeContextCurrent', ctypes.c_byte, ptr)
    try:
        if not ctx or not current(ctx):
            raise RuntimeError('Wave writer could not open a context')
        name = bind('alcGetString', ctypes.c_char_p, ptr, i)(dev, 0x1013).decode()
        version = bind('alGetString', ctypes.c_char_p, i)(0xB002).decode()
        if 'Wave File Writer' not in name:
            raise RuntimeError('Expected isolated Wave File Writer, found ' + name)
        tone = array.array('h', (int(12000 * math.sin(n * 2 * math.pi / 96)) for n in range(24000)))
        buf, src = u(), u()
        bind('alGenBuffers', None, i, ctypes.POINTER(u))(1, ctypes.byref(buf))
        bind('alBufferData', None, u, i, ptr, i, i)(
            buf.value, 0x1101, tone.buffer_info()[0], len(tone) * 2, 48000
        )
        bind('alGenSources', None, i, ctypes.POINTER(u))(1, ctypes.byref(src))
        bind('alSourcei', None, u, i, i)(src.value, 0x1009, buf.value)
        bind('alSourcePlay', None, u)(src.value)
        time.sleep(0.75)
    finally:
        current(None)
        if ctx:
            bind('alcDestroyContext', None, ptr)(ctx)
        bind('alcCloseDevice', ctypes.c_byte, ptr)(dev)
    with (destination / 'openal-mix.wav').open('rb') as stream:
        _, rate, channels, _ = wave_header(stream)
        pcm = array.array('h', stream.read())
    if max(pcm) < 3000:
        raise RuntimeError('Isolated writer did not deliver audible stereo PCM')
    return dict(device=name, version=version, peak=max(pcm), frames=len(pcm) // channels, rate=rate)


def wave_header(stream):
    if stream.read(4) != b'RIFF' or len(stream.read(4)) != 4 or stream.read(4) != b'WAVE':
        raise ValueError('OpenAL did not write RIFF WAVE')
    valid = False
    rate, channels, bits = 0, 0, 0
    while True:
        name, length = struct.unpack('<4sI', stream.read(8))
        if name == b'data':
            if not valid:
                raise ValueError('Expected stereo 16-bit PCM WAVE')
            return stream.tell(), rate, channels, bits // 8
        data = stream.read(length + (length & 1))
        if name == b'fmt ':
            tag, channels, rate, _, _, bits = struct.unpack_from('<HHIIHH', data)
            if tag == 0xFFFE and len(data) >= 40:
                tag = struct.unpack_from('<I', data, 24)[0]
            valid = (tag, channels, bits) == (1, 2, 16) and 16000 <= rate <= 192000


def aligned_windows(mix, reference, rate, sound, anchor):
    """Test disjoint raw PCM windows at the time fixed by a clean independent part of the same sound."""
    import numpy as np

    start = round(anchor['mixerStartSeconds'] * rate)
    first, last = [round(sound[k] * rate) for k in ('windowStartSeconds', 'windowEndSeconds')]
    width = round(0.008 * rate)
    values, gains = [], []
    for i in range(first, last - width + 1, width):
        ref = reference[i : i + width]
        segment = mix[start + i : start + i + width]
        if len(segment) != width or np.linalg.norm(ref) < 0.01:
            continue
        dot = segment.T @ ref
        normalized = dot / np.maximum(np.linalg.norm(segment, axis=0) * np.linalg.norm(ref), 1e-6)
        values.append(float(min(normalized)))
        if min(normalized) >= 0.98:
            gains.append(dot / ((ref @ ref) * 32768))
    gain_db = (20 * np.log10(np.maximum(np.median(gains, axis=0), 1e-9))).tolist() if gains else []
    consistent = (
        len(gains) >= 4
        and len(values) > 0
        and sum(v >= 0.9 for v in values) >= len(values) / 2
        and all(abs(db - anchor['gainDb']) < 2 for db in gain_db)
        and abs(sound['mixerStartSeconds'] - anchor['mixerStartSeconds']) <= 0.002
    )
    segment = mix[max(0, start + first) : start + last]
    sound['independentWindows'] = dict(
        anchorCue=anchor['cue'],
        anchorCorrelation=anchor['correlation'],
        windowMillis=8,
        eligibleWindows=len(values),
        bothChannelCorrelation90=sum(v >= 0.9 for v in values),
        bothChannelCorrelation98=len(gains),
        channelGainDb=gain_db,
        clippedSamples=int(np.count_nonzero(abs(segment) >= 32767)),
    )
    if consistent:
        sound['measured'] = True
        sound['gainDb'] = max(gain_db)
        sound['verificationMethod'] = (
            'same onset and gain in independent 8ms windows of both recorded channels'
        )


def audio_cues(directory, sounds, pcm, start, mix_rate, diagnostic=False):
    # Use the candidate's real assets only as measurement references against the independently recorded mix.
    # Both audio channels and a later segment of the impact are measured separately.
    from io import BytesIO
    from zipfile import ZipFile
    import numpy as np
    import soundfile as sf
    from scipy.signal import correlate, resample_poly

    artifacts = json.loads((directory / 'plan.json').read_text(encoding='utf-8'))['artifacts']
    candidate = next(v for v in artifacts if v['modId'] == 'gtmb')
    mix = np.asarray(pcm, dtype=np.float64).reshape(-1, 2)
    checks = []
    # Fit the louder registered impacts first. The second charge in a replacement overlaps the first
    # impact's thunder. Remove only those fitted impacts from a temporary analysis buffer.
    # The MP4 always takes its audio directly from the original OpenAL WAV.
    charge_mix = mix.copy()
    with ZipFile(candidate['path']) as jar:
        for sound in sorted(sounds, key=lambda event: '.charge' in event['asset']):
            asset = sound['asset'].split('.')[-1]
            wave, rate = sf.read(BytesIO(jar.read('assets/gtmb/sounds/assembly/' + asset + '.ogg')))
            if rate != 48000 or wave.ndim != 1:
                raise ValueError('Unexpected assembly cue reference format')
            if rate != mix_rate:
                scale = math.gcd(rate, mix_rate)
                wave = resample_poly(wave, mix_rate // scale, rate // scale)
                rate = mix_rate
            nominal = (sound['nano'] - start) / 1e9
            probes = (
                [('charge', 0.16, 0.49)]
                if asset.startswith('charge')
                else [('impact', 0.012, 0.14), ('lateThunder', 0.16, 0.50), ('tail', 0.86, 1.39)]
            )
            impact_start = None
            issued_start = len(checks)
            for cue, first, last in probes:
                ref = wave[round(first * rate) : round(last * rate)]
                left = max(0, round((nominal + first - 0.28) * rate))
                right = min(len(mix), round((nominal + last + 0.48) * rate))
                signal = (charge_mix if cue == 'charge' else mix)[left:right]
                ref_norm = float(np.linalg.norm(ref))
                if len(signal) < len(ref) or ref_norm == 0:
                    raise ValueError('Missing native PCM around ' + cue)
                best_score, best_time, gain = 0, 0, 0
                for channel in signal.T:
                    corr = correlate(channel, ref, mode='valid', method='fft')
                    energy = np.r_[0.0, np.cumsum(channel * channel)]
                    levels = np.maximum(energy[len(ref) :] - energy[: -len(ref)], 1.0)
                    coeff = np.abs(corr) / (ref_norm * np.sqrt(levels))
                    index = int(np.argmax(coeff))
                    if coeff[index] > best_score:
                        best_score, best_time = float(coeff[index]), (left + index) / rate - first
                        gain = abs(float(corr[index])) / (ref_norm * ref_norm * 32768)
                if cue == 'impact' and best_score > 0.65:
                    impact_start = best_time
                    pos = round(best_time * rate)
                    begin = pos + round(first * rate)
                    end = begin + len(ref)
                    if pos >= 0 and end <= len(mix):
                        gains = (mix[begin:end].T @ ref) / (ref_norm * ref_norm)
                        length = min(len(mix) - pos, len(wave))
                        charge_mix[pos : pos + length] -= wave[:length, None] * gains
                # A replacement's next native charge overlaps the first impact tail. Accept that
                # masked tail only at the start delay independently measured on the main impact.
                threshold = 0.12 if cue == 'tail' else 0.65
                measured = best_score >= threshold and (
                    cue != 'tail' or (impact_start is not None and abs(best_time - impact_start) <= 0.01)
                )
                checks.append(
                    dict(
                        asset=asset,
                        motion=sound.get("motion"),
                        cue=cue,
                        mixerStartSeconds=best_time,
                        handlerSeconds=nominal,
                        lagSeconds=best_time - nominal,
                        correlation=best_score,
                        measured=measured,
                        minimumCorrelation=threshold,
                        issued=not sound.get('expectedOnly', False),
                        windowStartSeconds=first,
                        windowEndSeconds=last,
                        gainDb=20 * math.log10(gain) if gain and measured else None,
                    )
                )
            issued = checks[issued_start:]
            for probe in issued:
                if probe['measured']:
                    continue
                anchors = [
                    a
                    for a in issued
                    if a is not probe
                    and a['measured']
                    and a['correlation'] >= 0.97
                    and a.get('gainDb') is not None
                    and a['cue'] in ('impact', 'lateThunder', 'tail')
                ]
                if anchors:
                    aligned_windows(mix, wave, rate, probe, max(anchors, key=lambda a: a['correlation']))
                if not probe['measured'] and not diagnostic:
                    raise ValueError(
                        f"Could not identify {asset} {probe['cue']} in the real game mixer (coefficient {probe['correlation']:.3f})"
                    )
    return checks


def contact_nano(views):
    """Recover the contact clock even when no sound was issued or a frame straddled the tick."""
    after = next((v for v in views if float(v['ageTicks']) >= 0), None)
    before = next((v for v in reversed(views) if float(v['ageTicks']) < 0), None)
    if before and after:
        fraction = -float(before['ageTicks']) / (float(after['ageTicks']) - float(before['ageTicks']))
        return round(int(before['nano']) + fraction * (int(after['nano']) - int(before['nano'])))
    nearest = min(views, key=lambda v: abs(float(v['ageTicks'])))
    return round(int(nearest['nano']) - float(nearest['ageTicks']) * 50_000_000)


def sync_landmarks(checks, contacts, audio_manifest):
    import hashlib

    data = audio_manifest.read_bytes()
    score = json.loads(data)
    rows = {row['sector']: row for row in score['drops']}
    points = []
    for sound in checks:
        if not sound['measured'] or sound['cue'] not in ('charge', 'impact', 'lateThunder'):
            continue
        sector = rows[int(sound['asset'][-1])]
        delay = (sector['contactSample'] - sector['reportStartSample']) / score['sampleRate']
        if sound['cue'] == 'lateThunder':
            delay += sector['thunderDelaySeconds']
        elif sound['cue'] == 'charge':
            delay = 0
        at = sound['mixerStartSeconds'] + delay
        points.append(
            dict(
                motion=sound['motion'],
                cue=sound['cue'],
                clipSeconds=at,
                relativeToContactMillis=1000 * (at - contacts[sound['motion']]),
            )
        )
    return dict(source=str(audio_manifest.resolve()), sha256=hashlib.sha256(data).hexdigest(), points=points)


def verify_lossless_frames(directory, rows):
    """Transcode complete bottom-up framebuffer bitmaps after recovery and verify every RGB byte."""
    from concurrent.futures import ThreadPoolExecutor
    import hashlib
    from PIL import Image

    def convert(row):
        bmp = directory / 'frames' / row['image']
        png = bmp.with_suffix('.png')
        with Image.open(bmp) as raw:
            rgb = raw.convert('RGB')
            original = rgb.tobytes()
            if not png.exists():
                pending = png.with_suffix('.png.tmp')
                rgb.save(pending, format='PNG', compress_level=1)
                pending.replace(png)
        with Image.open(png) as result:
            if result.mode != 'RGB' or result.size != (960, 450) or result.tobytes() != original:
                raise ValueError('Lossless PNG differs from raw framebuffer ' + bmp.name)
        return dict(row, rawImage=bmp.name, image=png.name, rgbSHA256=hashlib.sha256(original).hexdigest())

    with ThreadPoolExecutor(max_workers=4) as pool:
        frames = list(pool.map(convert, rows))
    if [int(Path(f['image']).stem) for f in frames] != list(range(len(frames))):
        raise ValueError('Native framebuffer sequence has a gap')
    with (directory / 'lossless-frames.csv').open('w', encoding='ascii', newline='') as log:
        writer = csv.DictWriter(log, fieldnames=list(frames[0]))
        writer.writeheader()
        writer.writerows(frames)
    return frames


def lighting_frames(directory, frames):
    """Keep actual lossless FBO frames in matched daylight with their world projection and ground landmark."""
    import shutil
    import statistics

    world = json.loads((directory / 'server-result.json').read_bytes())['assembly']['dev10']
    build, _, replace = world
    capture = [
        f
        for f in frames
        if f['role'] == 'operator' and f.get('worldTick') and abs(float(f['effectiveFov']) - 62) < 0.08
    ]
    folder = directory / 'native-light-review'
    folder.mkdir(exist_ok=True)
    selected = {}

    static_frames = [f for f in capture if not f['job']]
    if not static_frames:
        raise ValueError('No static camera samples for native daylight')
    centre = [statistics.median(float(f[k]) for f in static_frames) for k in ('landmarkX', 'landmarkY')]

    def displacement(frame):
        return math.hypot(float(frame['landmarkX']) - centre[0], float(frame['landmarkY']) - centre[1])

    def at_tick(name, tick, earliest=None, latest=None):
        # A frame can be outside the drawn job while recoil is still settling. Match the actual projection.
        lo = max(tick - 20, earliest) if earliest is not None else tick - 20
        hi = min(tick + 20, latest) if latest is not None else tick + 20
        candidates = [f for f in static_frames if lo <= int(f['worldTick']) <= hi and displacement(f) <= 1]
        if not candidates:
            raise ValueError('No stable daylight frame within one second of the reference: ' + name)
        selected[name] = min(candidates, key=lambda f: abs(int(f['worldTick']) - tick))

    def at_age(name, phase, motion, age, role='operator'):
        views = [f for f in frames if f['role'] == role and f['operation'] == phase and f['motion'] == motion]
        selected[name] = min(views, key=lambda f: abs(float(f['ageTicks']) - age))

    at_tick('01-empty-native-grass', build['beginTick'] - 12, latest=build['beginTick'] - 1)
    at_age('02-new-shell-entering', 'BLUEPRINT', 'DROP', -5.5)
    at_age('03-new-shell-approaching', 'BLUEPRINT', 'DROP', -0.7)
    at_age('04-new-contact-impact', 'BLUEPRINT', 'DROP', 0.65)
    at_age('05-new-after-impulse', 'BLUEPRINT', 'DROP', 10)
    at_tick('06-new-native-static', build['visualSettledTick'] + 18, earliest=build['visualSettledTick'])
    at_tick('07-old-native-before-payment', replace['beginTick'] - 30, latest=replace['beginTick'] - 1)
    at_age('08-old-shell-before-crush', 'REPLACE', 'CRUSH', -7)
    at_age('09-new-replacement-approaching', 'REPLACE', 'DROP', -0.7)
    at_tick('10-new-native-after-replacement', replace['visualSettledTick'] + 18, earliest=replace['visualSettledTick'])
    for role in ['operator', 'observer-replay']:
        for motion, delta, label in [
            ('CRUSH', 0.55, 'old-plus-055'),
            ('CRUSH', 1.15, 'old-plus-115'),
            ('DROP', -0.30, 'new-minus-030'),
        ]:
            views = [
                f
                for f in frames
                if f['role'] == role and f['operation'] == 'REPLACE' and f['motion'] == motion
            ]
            at = contact_nano(views) + round(delta * 1e9)
            selected[role + '-' + label] = min(
                (f for f in frames if f['role'] == role), key=lambda f: abs(int(f['nano']) - at)
            )
    proof = {}
    steady = [
        selected[name]
        for name in [
            '01-empty-native-grass',
            '06-new-native-static',
            '07-old-native-before-payment',
            '10-new-native-after-replacement',
        ]
    ]
    if any(f['job'] for f in steady):
        raise ValueError('Static light reference overlaps an animation')
    for name, f in selected.items():
        if Path(f['image']).suffix != '.png':
            raise ValueError('Native light reference requires an original lossless framebuffer sample')
        shutil.copyfile(directory / 'frames' / f['image'], folder / (name + '.png'))
        proof[name] = dict(
            f,
            landmarkDisplacementPixels=displacement(f),
        )
    (folder / 'frames.json').write_text(json.dumps(proof, indent=2), encoding='utf-8')
    if (
        any(abs(float(f['effectiveFov']) - 62) > 0.08 for f in selected.values())
        or any(
            abs(float(f['rain'])) > 0.001 or not 5998 <= int(f['dayTime']) % 24000 <= 6002
            for f in selected.values()
        )
        or len({f['gamma'] for f in selected.values()}) != 1
        or any(proof[name]['landmarkDisplacementPixels'] > 1 for name in proof if selected[name] in steady)
    ):
        raise ValueError('Lossless native daylight, projection or static landmark differs between shots')
    return proof


def movie(directory, ffmpeg, reference=None, diagnostic=False, audio_reference=None):
    audio_log = (directory / 'openal.log').read_text(encoding='utf-8', errors='replace')
    devices = [line.rsplit('"', 2)[1] for line in audio_log.splitlines() if 'Created device ' in line]
    playback = [line.split('Added ', 1)[1] for line in audio_log.splitlines() if ' for playback' in line]
    expected_wave = (directory / 'openal-mix.wav').resolve().as_posix().casefold()
    if (
        not devices
        or set(devices) != {'OpenAL Soft on Wave File Writer'}
        or set(playback) != {'"wave" for playback'}
        or expected_wave not in audio_log.replace('\\\\', '/').casefold()
    ):
        raise ValueError('The game did not direct playback exclusively to the owned OpenAL Wave File Writer')
    with (directory / 'frames.csv').open(encoding='ascii', newline='') as file:
        frames = list(csv.DictReader(file))
    if frames and Path(frames[0]['image']).suffix == '.bmp':
        frames = verify_lossless_frames(directory, frames)
    if frames and 'effectiveFov' in frames[0]:
        lighting_frames(directory, frames)
    sound_receipt = directory / 'client-90.json'
    if sound_receipt.is_file():
        sounds = json.loads(sound_receipt.read_bytes())['sounds']
    elif diagnostic:
        sounds = []
    else:
        raise ValueError('Native SoundHandler receipt is missing')
    wav_path = directory / 'openal-mix.wav'
    with wav_path.open('rb') as stream:
        data_start, rate, channels, bits = wave_header(stream)
    # Anchor the camera clock to observed file growth while the mixer is running. Windows writes in
    # buffered quanta, so use the median slope-one offset and report residuals instead of assuming startup time.
    samples = [
        (int(f['nano']) / 1e9, (int(f['wavBytes']) - data_start) / (rate * channels * bits)) for f in frames
    ]
    offsets = sorted(t - n for n, t in samples)
    offset = offsets[len(offsets) // 2]
    p95 = sorted(abs(t - n - offset) for n, t in samples)[int(0.95 * (len(samples) - 1))]
    if p95 > 0.15:
        raise ValueError(f'OpenAL to render clock residual P95 is {p95:.3f}s')
    roles = {}
    for f in frames:
        if f['job']:
            roles.setdefault((f['role'], f['operation'], f['job']), []).append(f)
    # A late thunder tail can overlap the next operation. Assign cues against the drawn job's own
    # motion/contact clock before cropping, so an adjacent job can never donate a missing charge or impact.
    by_job = {key: [] for key in roles}
    for sound in sounds:
        variant = int(sound['asset'][-1])
        age = -[20, 18, 19, 16][variant] if '.charge' in sound['asset'] else 0
        candidates = []
        for key, views in roles.items():
            if key[0] != sound['role']:
                continue
            for motion in {f['motion'] for f in views}:
                frame = min(
                    (f for f in views if f['motion'] == motion), key=lambda f: abs(float(f['ageTicks']) - age)
                )
                prediction = int(frame['nano']) + (age - float(frame['ageTicks'])) * 50_000_000
                candidates.append((abs(sound['nano'] - prediction), key, motion))
        if candidates:
            delta, key, motion = min(candidates)
            if delta < 1_750_000_000:
                by_job[key].append(dict(sound, motion=motion))
    outputs = []
    for (role, op, job), views in roles.items():
        name = {'BLUEPRINT': 'place', 'AREA_DEMOLISH': 'dismantle', 'REPLACE': 'replace'}.get(op)
        if name is None:
            continue
        first, last = int(views[0]['nano']), int(views[-1]['nano'])
        events = by_job[(role, op, job)]
        impacts = [s for s in events if s['asset'].startswith('assembly.impact')]
        charges = [s for s in events if s['asset'].startswith('assembly.charge')]
        motions = {f['motion'] for f in views}
        contacts = {motion: contact_nano([f for f in views if f['motion'] == motion]) for motion in motions}
        missing = {
            'charges': len(motions - {s['motion'] for s in charges}),
            'impacts': len(motions - {s['motion'] for s in impacts}),
        }
        if len(impacts) + missing['impacts'] != len(motions) or len(charges) + missing['charges'] != len(
            motions
        ):
            raise ValueError('Duplicate game sound for the same motion in ' + job)
        if any(missing.values()) and not diagnostic:
            raise ValueError('Missing charge or impact in received game sounds for ' + job)
        # Preserve the actual cadence on each run, including the late tail of the last impact.
        start = min(
            first - 400_000_000,
            min([s['nano'] for s in charges] + [min(contacts.values()) - 1_000_000_000]) - 400_000_000,
        )
        last_contact = max([s['nano'] for s in impacts] + list(contacts.values()))
        stop = max(last + 500_000_000, last_contact + 3_000_000_000)
        capture = [f for f in frames if start <= int(f['nano']) <= stop]
        if len(capture) < 15 or int(capture[-1]['nano']) < last_contact + 2_650_000_000:
            raise ValueError('Continuous game frames did not cover the delayed thunder')
        start = int(capture[0]['nano'])
        duration = (int(capture[-1]['nano']) - start) / 1e9
        audio_begin = start / 1e9 + offset
        with wav_path.open('rb') as wav:
            wav.seek(data_start + round(audio_begin * rate) * channels * bits)
            pcm = array.array('h', wav.read(round(duration * rate) * channels * bits))
        if len(pcm) < round((duration - 0.05) * rate) * channels or max(map(abs, pcm), default=0) < 64:
            raise ValueError('Game audio missing or silent in ' + job)
        suffix = '-diagnostic' if diagnostic else ''
        stem = directory / f'dev10-{name}-{role}{suffix}'
        concat = stem.with_suffix('.ffconcat')
        rows = ['ffconcat version 1.0']
        for n, f in enumerate(capture):
            rows.extend(["file 'frames/" + f['image'] + "'", 'option framerate 1000'])
            if n + 1 < len(capture):
                rows.append('duration %.6f' % ((int(capture[n + 1]['nano']) - int(f['nano'])) / 1e9))
        concat.write_text('\n'.join(rows) + '\n', encoding='ascii')
        film = stem.with_suffix('.mp4')
        diagnostic_label = (
            'DIAGNOSTIC'
            + ('  MISSING CHARGE' if missing['charges'] else '')
            + ('  MISSING IMPACT' if missing['impacts'] else '')
        )
        if not sound_receipt.is_file():
            diagnostic_label = 'DIAGNOSTIC  NO SOUND RECEIPT'
        overlay = (
            r"fps=30,drawtext=fontfile='C\:/Windows/Fonts/consola.ttf':text='"
            + diagnostic_label
            + r"   %{pts\:hms}':x=12:y=10:fontsize=16:fontcolor=white:box=1:boxcolor=black@0.65"
        )
        subprocess.run(
            [
                str(ffmpeg),
                '-nostdin',
                '-hide_banner',
                '-loglevel',
                'error',
                '-y',
                '-f',
                'concat',
                '-safe',
                '0',
                '-i',
                str(concat),
                '-ss',
                f'{audio_begin:.6f}',
                '-i',
                str(wav_path),
                '-t',
                f'{duration:.6f}',
                '-map',
                '0:v',
                '-map',
                '1:a',
                '-vf',
                overlay if diagnostic else 'fps=30',
                '-c:v',
                'libx264',
                '-crf',
                '17',
                '-pix_fmt',
                'yuv420p',
                '-c:a',
                'aac',
                '-b:a',
                '192k',
                '-movflags',
                '+faststart',
                str(film),
            ],
            check=True,
        )
        evidence = dict(
            role=role,
            operation=name,
            job=job,
            frames=len(capture),
            seconds=duration,
            mixerSampleRate=rate,
            outputDevice=devices[0],
            mixerVersion=next(
                line.split("Initializing library ", 1)[1]
                for line in audio_log.splitlines()
                if "Initializing library " in line
            ),
            clockResidualP95Seconds=p95,
            pcmPeak=max(map(abs, pcm)),
            mixerStartSeconds=audio_begin,
            events=[dict(s, clipSeconds=(s['nano'] - start) / 1e9) for s in events],
            file=film.name,
        )
        evidence['soundEventReceiptAvailable'] = sound_receipt.is_file()
        evidence['missingIssuedCues'] = missing if sound_receipt.is_file() else None
        probes = list(events)
        for motion, at in contacts.items():
            for kind, emitted, delay in [('impact', impacts, 0), ('charge', charges, 1_000_000_000)]:
                if not any(s['motion'] == motion for s in emitted):
                    probes.append(
                        dict(
                            asset='assembly.' + kind + '0', motion=motion, nano=at - delay, expectedOnly=True
                        )
                    )
        evidence['measuredAudio'] = audio_cues(directory, probes, pcm, start, rate, diagnostic)
        evidence['soundVerified'] = not any(missing.values()) and all(
            v['measured'] for v in evidence['measuredAudio']
        )
        evidence['diagnostic'] = diagnostic
        import shutil

        evidence['keyFrames'] = []
        evidence['contactSeconds'] = {}
        evidence['preparation'] = {}
        for motion in sorted({v['motion'] for v in views}):
            samples = [v for v in views if v['motion'] == motion]
            contact = contacts[motion]
            before = [f for f in samples if float(f['ageTicks']) < 0]
            approach = before[-1] if before else samples[0]
            if 'nativeReadyParts' in approach:
                stamps = [
                    int(approach[k])
                    for k in ('firstPartTick', 'partsSealedTick', 'nativeReadyTick', 'clockReceivedTick')
                ]
                arrived = int(approach['receivedParts'])
                compiled = int(approach['nativeReadyParts'])
                verified = bool(
                    before
                    and arrived
                    and compiled == arrived
                    and stamps[0] >= 0
                    and stamps == sorted(stamps)
                    and stamps[-1] <= int(approach['contactTick'])
                )
                evidence['preparation'][motion] = dict(
                    firstPage=stamps[0],
                    sealed=stamps[1],
                    nativeReady=stamps[2],
                    clockReceived=stamps[3],
                    start=int(approach['startTick']),
                    contact=int(approach['contactTick']),
                    receivedParts=arrived,
                    nativeReadyParts=compiled,
                    readyBeforeContact=verified,
                )
                if not verified and not diagnostic:
                    raise ValueError('Native mesh was incomplete before contact in ' + job + '/' + motion)
            evidence['contactSeconds'][motion] = (contact - start) / 1e9
            for phase, age in (('approach', -0.75), ('contact', 0.5), ('afterglow', 10.0)):
                frame = min(samples, key=lambda f: abs(float(f['ageTicks']) - age))
                shot = directory / (
                    f'dev10-{name}-{role}-{motion.lower()}-{phase}' + Path(frame['image']).suffix
                )
                shutil.copyfile(directory / 'frames' / frame['image'], shot)
                evidence['keyFrames'].append(
                    dict(frame, phase=phase, file=shot.name, clipSeconds=(int(frame['nano']) - start) / 1e9)
                )
        if audio_reference:
            evidence['syncLandmarks'] = sync_landmarks(
                evidence['measuredAudio'], evidence['contactSeconds'], audio_reference
            )
        if reference is not None and role == 'operator':
            comparison = directory / f'dev10-{name}-comparison{suffix}.mp4'
            refinfo = json.loads((reference / f'dev10-{name}.json').read_text(encoding='utf-8'))
            game_contact = min(evidence['contactSeconds'].values())
            ref_contact = refinfo['events'][0]['at']
            left_delay, right_delay = max(0, game_contact - ref_contact), max(0, ref_contact - game_contact)
            filters = (
                f'[0:v]fps=30,tpad=start_mode=clone:start_duration={left_delay:.6f}:stop_mode=clone:stop_duration=6[l];'
                f'[1:v]fps=30,tpad=start_mode=clone:start_duration={right_delay:.6f}[r];'
                '[l][r]hstack=shortest=1[v]'
            )
            subprocess.run(
                [
                    str(ffmpeg),
                    '-nostdin',
                    '-hide_banner',
                    '-loglevel',
                    'error',
                    '-y',
                    '-i',
                    str(reference / f'dev10-{name}.mp4'),
                    '-i',
                    str(film),
                    '-filter_complex',
                    filters,
                    '-map',
                    '[v]',
                    '-map',
                    '1:a',
                    '-af',
                    f'adelay={round(right_delay*1000)}:all=1',
                    '-c:v',
                    'libx264',
                    '-crf',
                    '18',
                    '-pix_fmt',
                    'yuv420p',
                    '-c:a',
                    'aac',
                    '-movflags',
                    '+faststart',
                    str(comparison),
                ],
                check=True,
            )
            evidence.update(
                comparison=comparison.name,
                comparisonLeft='workbench',
                comparisonRight='game',
                gameContactSeconds=game_contact,
                referenceContactSeconds=ref_contact,
            )
        stem.with_suffix('.json').write_text(json.dumps(evidence, indent=2), encoding='utf-8')
        outputs.append(evidence)
    if {(v['role'], v['operation']) for v in outputs} != {
        (role, op) for role in ('operator', 'observer-replay') for op in ('place', 'dismantle', 'replace')
    }:
        raise ValueError('Missing one or more dev10 movies')
    return outputs


def compare(when_on, when_off):
    def arm(directory, mode):
        report = json.loads((directory / 'report.json').read_text(encoding='utf-8'))
        if (
            report['status'] != 'PASS'
            or report['scenario'] != 'assembly-dev10'
            or report['assembly'] != mode
            or report.get('captureMovie')
            or (directory / 'frames.csv').exists()
        ):
            raise ValueError('Performance requires successful unrecorded dev10 runs')
        identity = {a['modId']: a['sha256'] for a in report['artifacts']}
        site = json.loads((directory / 'server-2.json').read_text(encoding='utf-8'))
        site = [site['originX'], site['originY'], site['originZ']]
        assembly = report['serverResult']['assembly']
        client = assembly['client']
        measurements = []
        for work in assembly['dev10']:

            def gaps(start, stop):
                values = sorted(n / 1e6 for tick, n in client['sceneFrameGaps'] if start <= tick <= stop)
                return dict(
                    samples=len(values),
                    p95Millis=values[math.ceil(0.95 * len(values)) - 1] if values else None,
                    maxMillis=max(values, default=None),
                )

            measurements.append(
                dict(
                    operation=work['operation'],
                    changed=work['changed'],
                    unchanged=work['unchanged'],
                    debitBefore=work['bankBefore'],
                    debitAfter=work['bankAfter'],
                    oldToNew=work.get('oldToNewMaterials'),
                    nativeWorkerTicks=work['settledTick'] - work['beginTick'],
                    writesToEndTicks=work['settledTick'] - work['firstWriteTick'],
                    nativeExecutionMillis=(
                        work['nativeExecutionNanos'] / 1e6 if work.get('nativeExecutionNanos') else None
                    ),
                    workerElapsedMillis=work['workerElapsedNanos'] / 1e6,
                    serverBusiness=work.get('businessMspt'),
                    serverVisual=work.get('postCommitMspt'),
                    clientBusiness=gaps(work['beginTick'], work['settledTick']),
                    clientAnimation=gaps(work['settledTick'], work['visualSettledTick']),
                )
            )
        jobs = [j for j in assembly['jobs'] if not j['replay']]
        traffic = dict(
            visualPackets=sum(j['actorPackets'] for j in jobs),
            visualBytes=sum(j['actorBytes'] for j in jobs),
            allActorMaskPackets=assembly['actorMaskPackets'],
            allActorMaskBytes=assembly['actorMaskPayloadBytes'],
            renderedEffectFrames=client['effectFrames'],
            postprocessFrames=client['postFrames'],
            soundEvents=sum(s['role'] == 'operator' for s in client['sounds']),
        )
        return dict(
            runId=report['runId'],
            artifacts=identity,
            origin=site,
            display=report['constructionDisplay'],
            actor=report['actor'],
            operations=measurements,
            traffic=traffic,
        )

    on, off = arm(when_on, 'on'), arm(when_off, 'off')
    if any(on[k] != off[k] for k in ('artifacts', 'origin', 'display', 'actor')):
        raise ValueError('Animation switch runs differ in runtime, site, display or identity')
    for a, b in zip(on['operations'], off['operations'], strict=True):
        if any(
            a[k] != b[k]
            for k in ('operation', 'changed', 'unchanged', 'debitBefore', 'debitAfter', 'oldToNew')
        ):
            raise ValueError('Animation switch affected a world change or material balance')
    return dict(animationOn=on, animationOff=off)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='action', required=True)
    model = commands.add_parser('export-model')
    model.add_argument('--materials', type=Path, required=True)
    model.add_argument('--output', type=Path, required=True)
    test = commands.add_parser('preflight')
    test.add_argument('--dll', type=Path, required=True)
    test.add_argument('--output', type=Path, required=True)
    render = commands.add_parser('encode')
    render.add_argument('--output', type=Path, required=True)
    render.add_argument('--ffmpeg', type=Path, required=True)
    render.add_argument('--reference', type=Path)
    render.add_argument(
        '--audio-reference', type=Path, help='Approved four-sector score manifest for cue timing'
    )
    render.add_argument(
        '--diagnostic',
        action='store_true',
        help='Timestamp the original frames and retain failed cue evidence',
    )
    comparison = commands.add_parser('compare')
    comparison.add_argument('--on', type=Path, required=True)
    comparison.add_argument('--off', type=Path, required=True)
    comparison.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    if args.action == 'export-model':
        export_model(args.materials, args.output)
    elif args.action == 'preflight':
        args.output.mkdir(parents=True, exist_ok=False)
        proof = preflight(args.dll, args.output)
        (args.output / 'preflight.json').write_text(json.dumps(proof, indent=2), encoding='utf-8')
        print(proof)
    elif args.action == 'compare':
        args.output.write_text(json.dumps(compare(args.on, args.off), indent=2), encoding='utf-8')
    else:
        print(
            json.dumps(
                movie(args.output, args.ffmpeg, args.reference, args.diagnostic, args.audio_reference),
                indent=2,
            )
        )
