"""Connect the GTMB construction fixture to its registered Linux server."""
import argparse
from contextlib import ExitStack, contextmanager
from hashlib import sha256
import importlib.util
import json
import math
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time
import uuid
import zipfile


if __name__ == '__main__':
    # The staged copy lives under the exact owned run, outside the shared CodeGT checkout.
    sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'code/tools/testlab'))

import client_prepare
import client_qa
from file_state import settings
import host
import preparation
from remote import Remote, stage_bundle


MODULE = 'gtmb'
HELPER = 'miaotest-host-client-qa.jar'
SERVER_FILE = re.compile(r'server-(?:[0-9]+|result)\.json')
CLIENT_FILE = re.compile(r'client-[0-9]+\.json')
FULL_CELLS = {'forge-full': 7561, 'center-full': 160544}
CARRIED = 'carried-controller-ebf'
CARRIED_CENTER = 'carried-controller-center'
CARRIED_QUICK = 'carried-controller-quick'
ASSEMBLY_AREA = 'assembly-area'
DEV10 = 'assembly-dev10'
FORMED_CENTER_GTSR_CONFIGS = ('config/gtsr/gtsr.cfg', 'config/gtsr.cfg')
FORMED_CENTER_PROFILE_FILE = 'gtmb-profile.py'
FORMED_DEMOLITION_ACTIONS = ('creative-baseline', 'creative-demolish', 'survival-demolish')


FORMED_TOPOLOGY_ACTIONS = ('shape-center-roundtrip', 'shape-center-main', 'shape-tower')


def fixture_flags(run, output, job):
    flags = ['-Dgtmb.testlab.dedicatedConstruction=true',
            '-Dmiaotest.host.actorUuid=' + client_qa.ACTOR_UUID,
            '-Dmiaotest.host.runId=' + run, '-Dmiaotest.host.receiptDir=' + str(output)]
    if job['cancelAfterOne']:
        flags.append('-Dgtmb.testlab.dedicatedCancellation=true')
    if job.get('scenario'):
        flags.append('-Dgtmb.testlab.dedicatedScenario=' + job['scenario'])
        if job['scenario'] not in (CARRIED, CARRIED_CENTER, CARRIED_QUICK, ASSEMBLY_AREA, DEV10):
            flags.append('-Dgtmb.testlab.previewOnly=true' if job['previewOnly'] else '-Dgtmb.testlab.paidConstruction=true')
    if job.get('formedAction'):
        flags.append('-Dgtmb.testlab.formedAction=' + job['formedAction'])
    if job.get('assembly') in ('on', 'off'):
        flags.append('-Dgtmb.testlab.assembly=' + job['assembly'])
    if job.get('lightStudy'):
        flags.append('-Dgtmb.testlab.lightStudy=true')
    if job.get('motionTrace'):
        flags.extend(('-Dgtmb.hologram.placementTiming=true',
                      '-Dgtmb.testlab.motionTrace=' + job['motionTrace']))
    return flags


def valid_run(value, run):
    return value.get('runId') == run


def animation_config(root, mode):
    path = host.unredirected(root / 'config/gtmb-animation.cfg')
    return {'path': str(path), 'module': MODULE, 'category': 'construction',
            'properties': {'enabled': ('B', 'true' if mode == 'on' else 'false')},
            'originalSHA256': host.sha(path) if path.is_file() else None}


def protect_gtsr(job):
    return bool(job['formedAction'] or job.get('protectGtsr'))


def server_configs(root, detailed=True, formed_action=False, assembly=None):
    for filename, category, setting in (('gtmb-testlab.cfg', 'testlab', 'enabled'),
                                        ('gtmb-diagnostics.cfg', 'diagnostics', 'detailedCheckpoints')):
        path = host.unredirected(root / 'config' / filename)
        yield {'path': str(path), 'module': MODULE, 'category': category,
               'properties': {setting: ('B', 'true' if setting == 'enabled' or detailed else 'false')},
               'originalSHA256': host.sha(path) if path.is_file() else None}
    if assembly in ('on', 'off'):
        yield animation_config(root, assembly)
    if formed_action:
        for name in FORMED_CENTER_GTSR_CONFIGS:
            path = host.unredirected(root / name)
            if (path.exists() and not path.is_file()) or (path.parent.exists() and not path.parent.is_dir()):
                raise ValueError('GTSR configuration path conflicts with another instance entry: ' + str(path))
            yield {'path': str(path), 'module': MODULE, 'kind': 'gtmb-runtime-protected',
                   'fixture': 'gtmb/center-full-formed-action',
                   'reason': 'Restore the original GTSR config bytes and presence after the temporary dependency exits',
                   'originalSHA256': host.sha(path) if path.is_file() else None}


def verify_server_gtsr_configs(root, prepared_configs):
    planned = {entry['path']: entry['originalSHA256'] for entry in prepared_configs}
    restored = {}
    for name in FORMED_CENTER_GTSR_CONFIGS:
        path = host.unredirected(root / name)
        sha256 = host.sha(path) if path.is_file() else None
        if (path.exists() and not path.is_file()) or sha256 != planned[str(path)]:
            raise RuntimeError('Registered GTSR configuration bytes or presence did not restore: ' + name)
        restored[name] = {'exists': path.is_file(), 'sha256': sha256}
    return restored


def report_server_gtsr_recovery(cleanup, root, prepared_configs, output):
    inventory = output / 'prepare-configs/inventory.json'
    if not inventory.is_file():
        return
    state = host.read(inventory)['state']
    cleanup['gtsrConfigurationRecoveryState'] = state
    if state == 'RESTORED':
        cleanup['gtsrConfigurationsRestored'] = verify_server_gtsr_configs(root, prepared_configs)


def gtmb_profile_path():
    return host.unredirected(preparation.profiles.repo_path(MODULE) / 'tools/testlab/profile.py')


def verify_formed_center_preparation(work, run):
    # Check the staged profile with the existing shared preparation module on an isolated run-owned fixture.
    probe = Path(tempfile.mkdtemp(prefix='formed-config-preparation-probe-', dir=work))
    root, evidence = probe / 'instance', probe / 'evidence'
    nested, legacy = (root / path for path in FORMED_CENTER_GTSR_CONFIGS)
    nested.parent.mkdir(parents=True)
    original = b'# verify existing bytes and absent config\r\n'
    nested.write_bytes(original)
    evidence.mkdir()
    with host.lease(root, run, evidence):
        entries = list(server_configs(root, formed_action=True))[-len(FORMED_CENTER_GTSR_CONFIGS):]
        with preparation.prepared(root, entries, run, evidence):
            if nested.read_bytes() != original or legacy.exists():
                raise RuntimeError('Shared Linux preparation did not preserve the GTSR config inputs')
            nested.write_bytes(b'changed by the mock runtime')
            legacy.write_bytes(b'created by the mock runtime')
        verify_server_gtsr_configs(root, entries)


@contextmanager
def use_formed_center_profile(work, run, expected_sha256, cleanup):
    staged = host.unredirected(work / FORMED_CENTER_PROFILE_FILE)
    if staged.parent != work or host.sha(staged) != expected_sha256:
        raise ValueError('Staged Linux GTMB profile SHA-256 or ownership does not match the run manifest')
    registered = gtmb_profile_path()
    if not registered.is_relative_to(host.ROOT):
        raise ValueError('Linux GTMB profile escaped the declared code root')
    if registered.exists() and not registered.is_file():
        raise ValueError('Registered Linux GTMB profile is not a file')
    original_sha = host.sha(registered) if registered.is_file() else None
    spec = importlib.util.spec_from_file_location('_gtmb_testlab_profile_' + run.replace('-', ''), staged)
    if spec is None or spec.loader is None:
        raise ValueError('Staged Linux GTMB profile cannot be loaded')
    adapter = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(adapter)
    load = preparation.profiles.load

    def run_profile(module, name='profile'):
        return adapter if module == MODULE and name == 'profile' else load(module, name)

    preparation.profiles.load = run_profile
    try:
        verify_formed_center_preparation(work, run)
        yield {'path': str(staged), 'sha256': expected_sha256, 'scopedToRun': True,
               'registeredProfileSHA256': original_sha, 'preparationVerified': True,
               'preparationSHA256': host.sha(host.unredirected(preparation.__file__))}
    finally:
        preparation.profiles.load = load
        current_sha = host.sha(registered) if registered.is_file() else None
        cleanup['registeredGtmbProfileUnchanged'] = current_sha == original_sha and (
            registered.is_file() or not registered.exists())


def verify_preview(receipt, run, scenario, diagnostics):
    samples = receipt['samples']
    if (len(samples) != 1 or samples[0].get('previewOnly') is not True or samples[0].get('restored') is not True
            or samples[0].get('constructionJobs') != 0 or samples[0].get('constructionPublications') != 0):
        raise ValueError('Expected one owned cold preview sample')
    sample = samples[0]['client']
    cells = FULL_CELLS[scenario]
    frames = sample['materialFrames']
    if (not valid_run(sample, run) or sample['actor'] != client_qa.ACTOR_UUID or sample['scenario'] != scenario
            or sample['nativeTcp'] is not True or sample['allLayers'] is not True or sample['view'] != 0
            or (sample['displayWidth'], sample['displayHeight']) != (1280, 720)
            or sample['previewCells'] != cells or (scenario == 'center-full'
            and (sample['main'], sample['sectorCount']) != (6, 6))
            or not 0 < sample['windowNanos'] <= sample['firstModelNanos'] <= sample['completeNanos']
            or not 0 < sample['targetInstallNanos'] <= sample['firstModelNanos']
            or not 0 < frames['first']['submittedCells'] <= cells or frames['complete']['submittedCells'] != cells
            or frames['complete']['full'] is not True):
        raise ValueError('Cold preview frame times, target or submitted material differ')
    if diagnostics:
        first, last = sample['meshFirst'], sample['meshComplete']
        if (first['meshId'] != last['meshId'] or first['compiledCells'] != frames['first']['submittedCells']
                or last['compiledCells'] != cells or not 0 < first['recordNanos'] < last['recordNanos']
                or last['advanceNanos'] < last['recordNanos'] or last['opaqueDrawNanos'] <= first['opaqueDrawNanos']
                or not 0 <= last['emptyOpaqueSections'] <= last['visitedSections']):
            raise ValueError('Client mesh diagnostics do not cover the exact material frames')
    for phase in ('BeforeModel', 'AfterModel'):
        if not 0 < sample['p95GuiFrameGap' + phase + 'Nanos'] <= sample['maxGuiFrameGap' + phase + 'Nanos']:
            raise ValueError('Missing or inconsistent GUI frame interval for ' + phase)
    return sample


def verify_carried(receipt, run):
    sample, = receipt['samples']
    client = sample['client']
    contest = sample['sharedLastController']
    refunds = sample['controllerRefunds']
    if (sample['scenario'] != CARRIED or client['scenario'] != CARRIED or not valid_run(client, run)
            or client['actor'] != receipt['actor'] or client['catalogCount'] != 3
            or not (0 < client['cancelledReview'] < client['acceptedReview'])
            or not sample['permissionRefusedAtOrigin'] or contest['second'] == client['actor']
            or [sample['linkedSecondAfterExtractRevoked'], sample['ownerDiskAfterDeniedDebit']] != [0, 1]
            or [r['source'] for r in refunds] != ['inventory', 'backpack']
            or any(sum(r['before']) != sum(r['restored']) or sum(r['before']) != 1 + sum(r['debited']) for r in refunds)
            or [contest[k] for k in ('withoutTerminal', 'firstDebit', 'competingDebit', 'restoredToDisk')] != [0, 1, 0, 1]
            or sample['controllersBefore'] != [1, 1, 1] or sum(sample['controllersAfter']) != 2
            or not sample['nativeFormed'] or not sample['restored'] or sample['bodyCells'] != 33
            or client['visiblePhysicalBlocks'] != 34 or client['formedScreenshot'] != 'screenshots/carried-formed.png'
            or sample['materialsBeforeConfirm'] != sample['controllersBefore']):
        raise ValueError('Carried controller catalog, finite payment, formation or recovery mismatch')
    if 'controllerEditRevision' in client and (
            client['lockedControllerFacing'] != client['formedControllerFacing'] or client['nudgeCount'] < 20
            or any(client[key] for key in ('nudgeGeometryBytes', 'nudgeDecodes',
                                           'nudgeMeshBuilds', 'nudgeSectionInvalidations'))):
        raise ValueError('The EBF preview changed its front or rebuilt geometry while nudging')
    if 'controllerEditRevision' in client and 'assembly' not in receipt:
        repeat = sample['second']
        repeated_client = sample['secondClient']
        if (not valid_run(repeat, run) or not valid_run(repeated_client, run)
                or repeated_client['actor'] != client['actor'] or not repeated_client['secondPrepareAttached']
                or not 0 < client['acceptedReview'] < repeated_client['secondReviewNonce']
                or not repeat['nativeFormed'] or repeat['physicalBlocks'] != 34
                or repeated_client['visiblePhysicalBlocks'] != 34 or sum(repeat['controllersAfter']) != 1
                or any(row[key] for row in repeat['stockAfter'] for key in ('inventory', 'backpack', 'ae'))
                or repeated_client['lockedControllerFacing'] != repeated_client['formedControllerFacing']):
            raise ValueError('Repeated EBF did not retain the draft, settle fresh payment or preserve its front')
    return client


def carried_server_readiness(remote):
    check = (
        "import host,json; "
        "i=host.registered(host.REGISTRY,'gtmb','server'); "
        "print(json.dumps(dict(availableMiB=host.require_memory()//1048576, "
        "java=str(host.require_java26(i['server_java'])), world=str(host.server_world(i)), "
        "leased=(i['_path']/'.testlab-host/lease.json').exists(), recovery=host.recovery_pending(i))))"
    )
    result = remote.ssh(['env', 'PYTHONPATH=' + str(remote.code / 'tools/testlab'), 'python3', '-B', '-c', check])
    ready = json.loads(result.stdout)
    if ready['leased'] or ready['recovery']:
        raise RuntimeError('Registered GTMB Linux server is occupied or awaiting recovery')
    return ready


def carried_motion(witness, sample):
    trace = sample.get("motion") or {}
    actual = [j["job"] for j in witness["jobs"] if not j["replay"] and j["operation"] == "BLUEPRINT"]
    if not trace.get("prefixFrames") or actual != [trace["job"]]:
        raise ValueError("Missing carried prefix or incorrect live job identity")
    click = trace["clickedAt"]
    events = {e["phase"]: e["at"] for e in trace["phases"] if e["request"] == trace["request"]}
    start = next((f for f in trace["timeline"] if f["world"] and f.get("advance", 0) > 0), None)
    if not start or not (click <= events["click"] <= events["begin"] <= events["moving_preview_submitted"]
            <= click + start["elapsedNanos"] < events["complete_seen"]):
        raise ValueError("Carried motion was not presented before the native terminal")
    if not any(f.get("authority") == actual[0] and f.get("world") and (f.get("geometry") or f.get("field"))
               for f in trace["timeline"]):
        raise ValueError("No presented handoff to the confirmed carried job")
    return start["frame"]


def verify_assembly(receipt, client, mode, output=None):
    witnessed = receipt['assembly']
    enabled = mode == 'on'
    if (witnessed['runId'] != client['runId'] or witnessed['client'] != client
            or witnessed['animationEnabled'] is not enabled or client['animationEnabled'] is not enabled
            or not witnessed['watcherRestored'] or client['frames'] <= 0):
        raise ValueError('Assembly witness did not match the actual client, config and recovery')
    operations = {row['operation'] for row in witnessed['actions']}
    if operations and (operations != {'BLUEPRINT', 'CUT', 'PASTE', 'AREA_DEMOLISH'} or not witnessed['cancelIssued']):
        raise ValueError('Production did not complete all area actions and the cancellation arm')
    jobs = {row['job']: row for row in witnessed['jobs']}
    if receipt['samples'] and 'performance' in receipt['samples'][0]:
        verify_center_performance(receipt['samples'][0], witnessed, client, jobs, enabled)
    sounds = client['sounds']
    if 'dev10' in witnessed:
        ledger = [(v['operation'],v['changed'],v['unchanged']) for v in witnessed['dev10']]
        if ledger != [('BUILD',4612,0),('DEMOLISH',4612,0),('REPLACE',4608,4)]:
            raise ValueError('Native dev10 paid writes or retained machine positions differ')
        build,demolish,replace=witnessed['dev10']
        initial=build['bankBefore']
        expected={k:v-((v+1)//2) for k,v in initial.items()}
        if build['bankAfter']!=expected or demolish['bankBefore']!=expected or demolish['bankAfter']!=initial:
            raise ValueError('Native dev10 build payment and dismantling recovery do not match the finite bank')
        counts=replace['bankBefore'].copy()
        for pair,count in replace['oldToNewMaterials'].items():
            old,new=pair.split(' => ')
            if old!=new:
                counts[old]+=count
                counts[new]-=count
        if counts!=replace['bankAfter']:
            raise ValueError('Actual dev10 replacement recovery and costs differ from the old/new appearances')
        if not client['sceneFrameGaps']:
            raise ValueError('No native dev10 frame intervals')
    if not enabled:
        if (jobs or sounds or any(client[key] for key in (
                'effectFrames', 'fieldFrames', 'postFrames', 'receivedUniqueParts', 'receivedDuplicateParts'))
                or any(witnessed[key] for key in ('actorMaskPackets', 'actorMaskPayloadBytes', 'secondMaskPackets'))):
            raise ValueError('Animation-off still sent or rendered an effect')
        return
    if (not jobs or client['effectFrames'] <= 0 or client['activeGroupPeak'] <= 0
            or client['receivedUniqueParts'] <= 0 or client['fieldFrames'] <= 0 or client['postFrames'] <= 0):
        raise ValueError('Animation-on did not render the actual incoming part, world field and post effect')
    if output is not None:
        console_log = (output / 'client-console.log').read_text(encoding='utf-8', errors='replace')
        if re.search(r'Could not load assembly impact shaders|Unable to load construction impact shader'
                     r'|(?:assembly-impact|impact-post)\.(?:vert|frag):.*\berror\b', console_log, re.I):
            raise ValueError('The running Windows client reported an assembly shader compile or link failure')
    if any(row['actorPackets'] != row['actorUniqueParts'] for row in jobs.values()):
        raise ValueError('Production duplicated an original visual part for the real client')
    roles = {'operator', 'observer-replay'} if any(row['replay'] for row in jobs.values()) else {'operator'}
    for role in roles:
        if not all(any(event['role'] == role and event['registered']
                       and re.fullmatch(r'assembly\.' + sound + '[0-3]', event['asset'])
                       for event in sounds) for sound in ('charge', 'impact')):
            raise ValueError('The live SoundHandler did not receive both registered cues for ' + role)
    for shot in client['screenshots']:
        row = jobs.get(shot['job'])
        if (not row or row['operation'] != shot['operation'] or row['replay'] != (shot['role'] == 'observer-replay')
                or row['replay'] and shot['heldItem']):
            raise ValueError('Assembly frame did not match its outgoing job and camera role')
        path = Path(shot['image'])
        if (len(path.parts) != 2 or path.parts[0] != 'screenshots' or not path.name.startswith('assembly-')
                or path.suffix != '.png' or output is not None and not (output / path).is_file()):
            raise ValueError('The real game frame was not preserved')
    if operations:
        if (not witnessed['watcherLeftAndReentered'] or not witnessed['differentDimensionRejected']
                or not witnessed['duplicateWireInjected'] or client['receivedDuplicateParts'] != 1):
            raise ValueError('Area watcher or exact retransmission evidence failed')
        if client['areaLandingFrames'] < 4 or client['areaLandingGapFrames']:
            raise ValueError('The visible area dropped a frame between the falling and landed meshes')
        for proof in witnessed['actions']:
            matching = [row for row in jobs.values() if row['operation'] == proof['operation'] and not row['replay']]
            if len(matching) != 1 or matching[0]['actorCells'] != proof['changedCells']:
                raise ValueError('Area world and exact outgoing appearance counts differ')
    if 'dev10' in witnessed:
        preparation = {}
        for event in witnessed['serverPreparation']:
            preparation.setdefault(event['job'], []).append(event)
        if set(preparation) != set(jobs):
            raise ValueError('Dev10 native viewers did not witness preparation for every job')
        for job, events in preparation.items():
            ticks = [event['worldTick'] for event in events]
            # The clock is the shared flight origin. Only a live small job may consume preparation time.
            row = jobs[job]
            lead = 28 if row['operation'] == 'BLUEPRINT' else 47
            if ([event['phase'] for event in events] != ['layout','firstPage','pagesSealed','ready','clock']
                    or sorted(ticks[:-1]) != ticks[:-1] or row['firstContact'] != ticks[-1] + lead
                    or row['firstContact'] < ticks[-2] + 8
                    or (row['replay'] and ticks[-1] < ticks[-2] + 8)
                    or (not row['replay'] and ticks[-1] > ticks[-2])):
                raise ValueError('Missing dev10 acknowledgement, flight overlap or contact fence for ' + job)
        for operation, count in (('BLUEPRINT',4612),('AREA_DEMOLISH',4612),('REPLACE',9216)):
            for role in ('operator','observer-replay'):
                replay = role=='observer-replay'
                matches=[j for j in jobs.values() if j['replay']==replay and j['operation']==operation]
                if len(matches)!=1 or matches[0]['actorCells']!=count or matches[0]['groups']!=1 or matches[0]['secondPackets']<=0:
                    raise ValueError('Incorrect native dev10 cell/recipient/group count for '+operation+'/'+role)
                camera=client['movieCameras'][role+'/'+operation]
                baseline=client['movieCameras']['operator/BLUEPRINT']
                x,y,z=witnessed['dev10Origin']
                expected=(x+34,y+26,z+42,math.degrees(math.atan2(17,-25)),math.degrees(math.atan2(12,math.hypot(17,25))))
                if any(abs(camera[k]-v)>.015 for k,v in zip(('x','y','z','yaw','pitch'),expected)):
                    raise ValueError('Native dev10 camera differs from the approved absolute eye and aim')
                if (camera['width'],camera['height'],camera['fov'])!=(960,450,62) or any(
                        abs(camera[k]-baseline[k])>.015 for k in ('x','y','z','yaw','pitch')) or camera['held']==replay:
                    raise ValueError('Dev10 camera or held item changed across rounds')
        return
    verify_replacement_appearances(receipt, jobs, client)
    for operation in {row['operation'] for row in jobs.values() if row['replay']}:
        operator = [shot for shot in client['screenshots'] if shot['role'] == 'operator' and shot['operation'] == operation]
        observer = [shot for shot in client['screenshots'] if shot['role'] == 'observer-replay' and shot['operation'] == operation]
        if not operator or not observer or any(
                abs(operator[0]['camera'][key] - observer[0]['camera'][key]) > .001
                for key in ('x', 'y', 'z', 'yaw', 'pitch')):
            raise ValueError('Operator and observer did not preserve the same live camera for ' + operation)
        if operations:
            for role_shots in (operator, observer):
                phases = {shot['phase'] for shot in role_shots}
                if 'contact' not in phases or not phases.intersection(('field-afterglow', 'settling')):
                    raise ValueError('Missing actual contact/post or field-only frame for ' + operation)
                if operation in ('BLUEPRINT', 'PASTE'):
                    if 'low-approach' not in phases:
                        raise ValueError('Missing visible low approach for ' + operation)
                    if not any(shot['phase'] == 'contact' and (shot['landedBatches'] or shot['terrainReadyParts'])
                               for shot in role_shots):
                        raise ValueError('The actual contact frame did not preserve landed geometry for ' + operation)


def paid_appearance(sample, witness):
    """The owner nonce was the job only in pre-generation receipts. Never choose a frame by arrival order."""
    if not any(key in sample for key in ('assemblyJob', 'assemblyGeneration', 'assemblyDimension')):
        return sample['request']
    import hashlib
    import struct
    if sample['actor'] != witness['actor'] or sample['assemblyGeneration'] <= 0:
        raise ValueError('Visual job belongs to another player or has no generation')
    payload = (uuid.UUID(sample['actor']).bytes + uuid.UUID(sample['request']).bytes
               + struct.pack('>qii', sample['assemblyGeneration'], sample['assemblyDimension'], 0))
    expected = str(uuid.UUID(bytes=hashlib.md5(payload, usedforsecurity=False).digest(), version=3))
    if expected != sample['assemblyJob']:
        raise ValueError('Visual job differs from the paid nonce, generation, dimension or operation')
    return expected


def verify_center_performance(sample, witness, client, jobs, enabled):
    server = sample['performance']
    player = sample['client']['performance']
    world = player['postCompleteWorld']
    minimum = world['windowNanos']
    if (minimum != 75_000_000_000 or world['durationNanos'] < minimum
            or server['postCompleteDurationNanos'] < minimum or world['frameIntervals'] <= 0
            or not 0 < world['p95FrameGapNanos'] <= world['maxFrameGapNanos']
            or not 0 < world['maxFrameGapAtNanos'] <= world['durationNanos']
            or server['postCompleteMspt']['samples'] <= 0
            or sum(item['count'] for item in server['finiteAeDebits']) != sample['deducted']):
        raise ValueError('Paid center performance windows or finite-stock identity did not match the fixture')
    for heap in (server['acceptedToCompleteHeap'], server['postCompleteHeap'],
                 player['confirmationToCompleteFrameHeap'], world['heap']):
        if (heap['samples'] < 2 or heap['peakUsedBytes'] < max(heap['initialUsedBytes'], heap['finalUsedBytes'])
                or min(heap['initialUsedBytes'], heap['finalUsedBytes']) <= 0
                or min(heap['gcCollections'], heap['gcMillis']) < 0):
            raise ValueError('Invalid heap sample or GC counters for a paid center window')
    traffic = client['animationTraffic']
    visual, mask, clock, ready = (traffic[key] for key in ('visualS2C', 'maskS2C', 'clockS2C', 'readyC2S'))
    if not enabled:
        if any(row['packets'] or row['payloadBytes'] for row in (visual, mask, clock, ready)):
            raise ValueError('Animation-off sent an actual Forge visual, mask or clock payload')
        return
    job = jobs.get(paid_appearance(sample, witness))
    if (len(jobs) != 1 or not job or visual['packets'] < job['actorPackets']
            or visual['payloadBytes'] != job['actorBytes'] or visual['payloadBytes'] <= 0
            or mask['packets'] != witness['actorMaskPackets']
            or mask['payloadBytes'] != witness['actorMaskPayloadBytes']
            or min(clock['packets'], ready['packets']) <= 0):
        raise ValueError('Forge payload counts did not agree with the paid center animation')


def verify_replacement_appearances(receipt, jobs, client):
    arms = receipt['samples'][0].get('formedTopologyEdits', ()) if receipt['samples'] else ()
    visual_keys = ('removedAppearances', 'installedAppearances')

    def same_world_edit(expected, actual):
        return all(sorted(expected[key]) == sorted(actual[key]) for key in visual_keys)

    for arm in arms:
        expected = arm['execution']
        if 'removedAppearances' not in expected:
            continue
        live = jobs.get(expected['request'])
        if not any(expected[key] for key in visual_keys):
            if live:
                raise ValueError('The unchanged or blocked native replacement sent visual parts')
            continue
        if not live or live['replay'] or live['operation'] != 'REPLACE' or not same_world_edit(expected, live):
            raise ValueError('Native replacement old/new part appearance differs from the world ledger')
        if all(expected[key] for key in visual_keys):
            replay = [row for row in jobs.values() if row['replay'] and row['operation'] == 'REPLACE']
            if (len(replay) != 1 or not same_world_edit(expected, replay[0])
                    or any(row['lastCrushContact'] >= row['firstDropContact'] for row in (live, replay[0]))):
                raise ValueError('The observed replacement did not remove the exact old parts before the exact install')
            if not all(receipt['assembly'].get(key) for key in (
                    'towerReplayEndStateStaged', 'towerReplayFootprintRestored')):
                raise ValueError('The replay did not preserve and recover the audited native end state')
            cameras = []
            for row, role in ((live, 'operator'), (replay[0], 'observer-replay')):
                landing = client.get('replacementLanding', {}).get(row['job'], {})
                shots = [shot for shot in client['screenshots'] if shot['job'] == row['job'] and shot['role'] == role]
                if (landing.get('role') != role or landing.get('frames', 0) <= 0 or landing.get('gaps') != 0
                        or not any(shot['phase'] == 'pre-contact' and shot['motion'] == 'CRUSH'
                                   and shot['drawnBatches'] > 0 for shot in shots)
                        or not any(shot['phase'] == 'contact' and shot['motion'] == 'CRUSH'
                                   and shot['postApplied'] for shot in shots)):
                    raise ValueError('The completed native replacement did not show the intact old part for ' + role)
                contact = next((shot for shot in shots if shot['phase'] == 'contact' and shot['motion'] == 'DROP'
                                and (shot['landedBatches'] or shot['terrainReadyParts'])), None)
                if (contact is None or not any(shot['phase'] == 'low-approach' and shot['motion'] == 'DROP'
                                               and shot['drawnBatches'] > 0 for shot in shots)):
                    raise ValueError('The completed native replacement did not show the falling and landed part for ' + role)
                cameras.append(contact['camera'])
            if any(abs(cameras[0][key] - cameras[1][key]) > .001 for key in ('x', 'y', 'z', 'yaw', 'pitch')):
                raise ValueError('The actual new piece landed in different camera views')


def verify_quick_carried(receipt, run):
    sample, = receipt['samples']
    first, second, third = (sample[k] for k in ('client', 'secondClient', 'shortageClient'))
    paid, shortage = sample['second'], sample['shortage']
    if (any(not valid_run(value, run) for value in (first, second, third, paid, shortage))
            or sample['scenario'] != CARRIED_QUICK or not sample['restored']
            or any(c['actor'] != receipt['actor'] or c['scenario'] != CARRIED_QUICK for c in (first, second, third))
            or not first['quickFloatingCancelled'] or not first['quickEscapeCancelled']
            or first['quickRepeatedUseCallbacks'] != 6 or not second['quickPreferencePersisted']
            or not second['secondPrepareAttached'] or not third['quickSkippedDialog']
            or not 0 < first['quickConfirmedIntent'] < second['quickLockedSkipIntent'] < third['quickRejectedIntent']
            or second['quickNativeRPresses'] != 4 or second['quickRotatedFacing'] != 5
            or second['quickRestoredFacing'] != 2 or second['formedControllerFacing'] != second['quickRestoredFacing']
            or second['quickRotatedScreenshot'] != 'screenshots/carried-second-rotated-front.png'):
        raise ValueError('Quick confirmations, native rotation, intent sequence or actor recovery differ')
    if (sample['controllerItem'].lower() != 'gregtech:gt.blockmachines@14101'
            or sample['lampItem'].lower() != 'appliedenergistics2:tile.blockquartzlamp@0'
            or sample['voucherItem'].lower() != 'gtmb:decoration_voucher@0'
            or not sample['defaultLampRule'] or sample['voucherPolicyBefore'] != sample['voucherPolicyAfter']
            or not sample['nativeFormed'] or not paid['nativeFormed'] or sample['bodyCells'] != 97
            or first['visiblePhysicalBlocks'] != 98 or paid['physicalBlocks'] != 98 or second['visiblePhysicalBlocks'] != 98
            or [sample['physicalLamps'], paid['physicalLamps']] != [54, 54] or sample['nativeReferenceHatches'] < 3
            or [sum(sample['controllersBefore']), sum(sample['controllersAfter']),
                sum(sample['secondControllersBefore']), sum(paid['controllersAfter'])] != [3, 2, 2, 1]
            or shortage['controllersBefore'] != paid['controllersAfter'] or sample['controllersAfterShortage'] != paid['controllersAfter']
            or [sample['vouchersBefore'], sample['vouchersAfter'], sample['secondVouchersBefore'],
                paid['vouchersAfter'], shortage['vouchersBefore'], shortage['vouchersAfter']] != [0, 0, 1, 0, 1, 1]
            or shortage['sentinelItem'].lower() != 'gregtech:gt.blockcasings4@0' or shortage['watchedCells'] != 125
            or sample['shortageWrites'] != 0 or shortage['stockBefore'] != shortage['stockAfter']):
        raise ValueError('Molecular assembler registration, world, voucher, controller or shortage settlement differs')

    def by_item(rows):
        result = {(row['item'].lower(), row['damage']): row for row in rows}
        if len(result) != len(rows):
            raise ValueError('Duplicate independently declared item')
        return result

    def count(row):
        return sum(row[key] for key in ('inventory', 'backpack', 'ae'))

    bills = [by_item(rows) for rows in (sample['stockBefore'], sample['stockAfter'], sample['secondStockBefore'],
                                        paid['stockAfter'], shortage['stockBefore'])]
    initial = bills[0]
    lamp = ('appliedenergistics2:tile.blockquartzlamp', 0)
    if (any(bill.keys() != initial.keys() for bill in bills) or sum(r['demand'] for r in initial.values()) != 97
            or {key for key, row in initial.items() if row['covered']} != {lamp} or initial[lamp]['demand'] != 54
            or sum(r['demand'] for r in initial.values() if r['hatch']) != sample['nativeReferenceHatches']):
        raise ValueError('Independent item or hatch identities are missing or incorrectly classified')
    sentinel = ('gregtech:gt.blockcasings4', 0)
    if sentinel not in initial or initial[sentinel]['demand'] <= 1:
        raise ValueError('Insufficient tungstensteel casing sentinel is missing from the native bill')
    for key, row in initial.items():
        expected = [row['demand'], 0, 0 if key == lamp else row['demand'], 0, int(key == sentinel)]
        if [count(bill[key]) for bill in bills] != expected:
            raise ValueError(f'Unexpected per-material net payment for {key}: {row}')
    return first


def verify_paid(receipt, run, scenario, action=None):
    if scenario == CARRIED:
        return verify_carried(receipt, run)
    if scenario == CARRIED_QUICK:
        return verify_quick_carried(receipt, run)
    if scenario == CARRIED_CENTER:
        sample, = receipt['samples']
        client = sample['client']
        if (not valid_run(client, run) or sample['scenario'] != scenario or client['scenario'] != scenario
                or sample['controllersAfter'] != [1, 1, 1] or sample['anchorWrites'] != 0 or not sample['restored']
                or client['catalogCount'] != 3 or client['completeCells'] != 46947 or client['nudgeCount'] < 20
                or client['meshBuildsAtLock'] <= 0
                or client['firstEditableNanos'] <= 0 or client['completeFrameNanos'] <= 0
                or client['cancelToEditableNanos'] <= 0 or client['cancelToCompleteFrameNanos'] <= 0
                or any(client[key] != 0 for key in ('nudgeGeometryBytes', 'nudgeDecodes', 'nudgeMeshBuilds',
                                                       'nudgeSectionInvalidations'))):
            raise ValueError('Carried center opening or local preview changed geometry, stock or world state')
        return client
    samples = receipt['samples']
    if len(samples) != 1:
        raise ValueError('Expected one full paid construction')
    sample = samples[0]
    client = sample['client']
    cells = (46947 if action == 'cold-one' else FULL_CELLS[scenario]) - 1
    sectors = 1 if action == 'cold-one' else 6 if scenario == 'center-full' else 0
    if (sample['scenario'] != scenario or sample['sources'] != 'ae-only' or sample['restored'] is not True
            or sample['nativeFormed'] is not True or sample['nativeSectors'] != sectors
            or any(sample[k] != cells for k in ('targetCells', 'writes', 'deducted', 'forgePlaceEvents'))
            or not valid_run(client, run) or client['scenario'] != scenario or client['request'] != sample['request']
            or client['actor'] != client_qa.ACTOR_UUID or client['sources'] != 4 or client['begins'] != 1
            or client['placed'] != cells or client['entry'] != 'material-control'):
        raise ValueError('Paid full structure, settlement, formation, actor or request mismatch')
    if not (0 < client['confirmToSendNanos'] <= client['confirmToTerminalNanos']
            <= client['confirmToFirstFrameAfterCompleteNanos']):
        raise ValueError('Paid construction click, native completion or presentation time mismatch')
    if not (0 <= client['p95FrameGapNanos'] <= client['maxFrameGapNanos'] and client['frameIntervals'] >= 0):
        raise ValueError('Invalid paid construction client frame intervals')
    ticks = sample['mspt']
    if not (0 < ticks['p50Nanos'] <= ticks['p95Nanos'] <= ticks['maxNanos']
            and 0 <= ticks['over50ms'] <= ticks['samples'] and ticks['samples'] > 0):
        raise ValueError('Invalid full construction server tick intervals')
    if not (0 < sample['serverBeginToFirstPlaceNanos'] <= sample['serverBeginToCompleteSubmitNanos']
            and 0 < sample['firstToLastNanos'] <= sample['serverBeginToCompleteSubmitNanos']
            and sample['serverLastPlaceToCompleteSubmitNanos'] >= 0):
        raise ValueError('Full construction server placement and submission boundaries differ')
    return client


def verify_demolition_formation(observed, fixture, client, first, baseline):
    witness = observed.get('formationWitness')
    if witness is None:
        if not baseline or first['beforeFormationRevision'] != fixture['formationRevision']:
            raise ValueError('The native player preparation and admission formation witness is missing')
        return
    initial, prepared, admitted = (witness[name] for name in ('initial', 'prepared', 'admitted'))
    layout = initial['layout']
    pieces = {(piece['name'], piece['a'], piece['b'], piece['c']) for piece in layout['pieces']}
    if (initial['revision'] <= 0 or initial['revision'] != fixture['formationRevision']
            or prepared['revision'] <= 0 or prepared['revision'] != admitted['revision']
            or admitted['revision'] != first['beforeFormationRevision']
            or prepared['request'] != client['prepareRequest'] or admitted['request'] != client['request']
            or prepared['targetRevision'] != client['targetRevision']
            or not 0 < prepared['sequence'] < admitted['sequence']
            or prepared['layout'] != layout or admitted['layout'] != layout
            or layout['main'] != 6 or layout['channels'].get('ore_center_sectors') != 6
            or layout['exact'] is not True or layout['ports'] != 4
            or not pieces or len(pieces) != len(layout['pieces'])
            or first['afterFormationRevision'] != -1
            or first['afterFormationReason'] != 'NATIVE_SITE_FORMATION_UNAVAILABLE'):
        raise ValueError('Native demolition preparation, admission and first break did not share the expected formation')


def verify_formed_demolition(receipt, run, action):
    observed = receipt['samples'][0]['formedCenterDemolition']
    fixture, client, first = observed['ready'], observed['client'], observed['firstNativeCell']
    count = FULL_CELLS['center-full']
    baseline = action == 'creative-baseline'
    creative = action != 'survival-demolish'
    committed, attempts = (0, 1) if baseline else (count, count)
    destination = 0 if creative else 1
    if (fixture['action'] != action or client['action'] != action or not valid_run(fixture, run)
            or not valid_run(client, run) or fixture['actor'] != client_qa.ACTOR_UUID
            or client['actor'] != fixture['actor'] or client['anchor'] != fixture['anchor']
            or len(fixture['anchor']) != 3 or (fixture['sourceMain'], fixture['sourceSectors']) != (6, 6)
            or fixture['creative'] is not creative or client['creative'] is not creative
            or fixture['destination'] != destination or client['destination'] != destination
            or any(data['bodyCells'] != count - 1 or data['controllerCells'] != 1 for data in (fixture, client))
            or client['prepareFields'] != 3 or client['nativeRightClick'] is not True
            or client['targetRevision'] <= 0 or client['formationRevision'] != fixture['formationRevision']
            or observed['request'] != client['request'] or observed['request'] == client['prepareRequest']
            or client['worldProjectionDraws'] != 0 or observed['restored'] is not True):
        raise ValueError('Demolition did not use the owned 6/6 center and exact confirmation scope')
    if action == 'survival-demolish':
        early, button = client['beforeDemolitionPress'], client['selectDemolition']
        if (early['drawPostFrames'] <= 0
                or not 0 < early['rightClickToLastDrawPostNanos'] <= early['rightClickToPressNanos']
                or early['bodyDrawn'] is not False or 'firstBodySubmission' in early
                or early['nativeStage'] != 'FORMED' or early['nativeDemolitionAvailable'] is not True
                or not isinstance(early['capturePending'], bool) or not isinstance(early['targetReady'], bool)
                or not isinstance(early['cells'], int) or early['cells'] < 0
                or early['beginsBeforePress'] != 0 or client['beginsBeforeConfirm'] != 0
                or button['targetKey'] != 'control.1722' or button['widgetEnabled'] is not True
                or button['targetInActualHovering'] is not True or button['pressHandled'] is not True
                or client['confirmationModelFree'] is not True):
            raise ValueError('Native Demolish must be clicked before the first center body draw and any BEGIN')
    phase = 'STOPPED' if baseline else 'COMPLETE'
    if (observed['phase'] != phase or client['phase'] != phase or client['count'] != committed
            or any(observed[name] != committed for name in ('terminalCount', 'nativeRemoved', 'worldWrittenCells'))
            or observed['nativeAttempts'] != attempts or observed['forgeBreakEvents'] != attempts
            or observed['settlements'] != 1 or observed['settlementsReturned'] != 1
            or any(observed[name] for name in ('writesBeforeAccepted', 'neighborWrites', 'looseItemSpawns', 'failure'))
            or observed['controllerLast'] is baseline or observed['neighborIntact'] is not True
            or observed['recoveryClear'] is not True or observed['exactDelivery'] is not True
            or (observed['capturedDropItems'] > 0) is creative):
        raise ValueError('Native demolition count, controller order, neighbor or settlement mismatch')
    verify_demolition_formation(observed, fixture, client, first, baseline)
    first_pos = tuple(x + delta for x, delta in zip(fixture['anchor'], (11, 15, -3)))
    if (tuple(first['position']) != first_pos or (first['block'], first['metadata']) != ('chisel:factoryblock', 3)
            or any(first[name] is not True for name in ('forgeEntered', 'forgeReturned', 'sourceIntactBeforeEvent',
                'sourceIntactAfterEvent', 'sourceOwnedBeforePost', 'exactSourceAfterPost'))
            or first['canceledBefore'] or first['canceledAfter']
            or first['afterFormationRevision'] >= 0
            or first['sourceOwnedAfterPost'] is baseline or first['removed'] is baseline):
        raise ValueError('The first native Forge event did not exhibit the measured ownership transition')
    if baseline:
        if not first['error'].endswith('原生拆除检查期间源格或操作上下文发生变化。') or not observed['nativeFailure']:
            raise ValueError('The v0.3.90 baseline stopped in a different native branch')
    elif first['error'] or observed['nativeFailure']:
        raise ValueError('The candidate still captured a native demolition error')
    return client


def verify_formed_topology(receipt, run, action):
    sample = receipt['samples'][0]
    arms = sample['formedTopologyEdits']
    cases = {
        'shape-center-roundtrip': (
            ('complete', 6, 6, 'ore_center_sectors', 6, 5, (160544, 136393, 1003, 25154, 502)),
            ('complete', 6, 6, 'ore_center_sectors', 5, 6, (136393, 160544, 25154, 1003, 502))),
        'shape-center-main': (
            ('complete', 6, 5, 'ore_center_sectors', 6, 6, (160544, 160544, 0, 0, 11003)),),
        'shape-tower': tuple((case, 1, 1, 'height', 4, 3, (34, 26, 1, 9, 0))
                             for case in ('complete', 'insufficient-stock', 'blocked-add', 'cancel-after-harvest')),
    }[action]
    restored = ('restored', 'topologyFootprintRestored', 'recoveryClear', 'inventoryAndSlotRestored',
                'positionAndRotationRestored', 'temporaryAeNetworkRemoved')
    if len(arms) != len(cases) or any(sample[key] is not True for key in restored):
        raise ValueError('The owned topology continuation or restoration is incomplete')
    if action == 'shape-tower':
        cap = sample['earlyTowerCap']
        if (cap['authorizedFourthFloorMembers'] != 0 or cap['preparationWorldWrites'] != 0
                or cap['originalRoofCellsPreserved'] != 9 or cap['capRestored'] is not True
                or cap['materialLedgerUnchanged'] is not True
                or (cap['liveLayoutPieces'], cap['authorizedMembers']) not in ((0, 0), (4, 0), (3, 26))
                or cap['liveLayoutPieces'] == 4 and len(cap['detachedSuccessfulPieces']) != 3
                or bool(cap['refusal']) != (cap['authorizedMembers'] == 0)):
            raise ValueError('The early roof case allowed stale fourth-floor authority or had side effects')
    previous, requests, clients = None, set(), []
    count_keys = ('sourceCells', 'targetCells', 'added', 'removed', 'swapped')
    for number, (arm, case) in enumerate(zip(arms, cases), start=1):
        outcome, source_main, target_main, channel, source_channel, target_channel, sizes = case
        source_cells, target_cells, added, removed, swapped = sizes
        ready, client, execution = (arm[key] for key in ('ready', 'client', 'execution'))
        tower = action == 'shape-tower'
        expected_routes = ({} if tower else {channel: source_channel}, {channel: target_channel})
        destination = 0 if tower else 1
        phase = arm['terminalPhase']
        mspt = arm['serverMspt']
        if (mspt['samples'] <= 0 or not 0 < mspt['p50Nanos'] <= mspt['p95Nanos'] <= mspt['maxNanos']
                or not 0 <= mspt['over50ms'] <= mspt['samples']
                or not 0 < arm['sourceWitnesses']['begin']['sampledNanos'] <= arm['nativeTerminalNanos']):
            raise ValueError(f'Topology arm {number} did not record the real native edit tick span')
        if (any(not valid_run(row, run) or row['action'] != action or row['arm'] != number
                or row['actor'] != client_qa.ACTOR_UUID or row['destination'] != destination
                for row in (ready, client)) or any(row['case'] != outcome for row in (ready, client))
                or ready['armCount'] != len(cases)
                or ready['anchor'] != client['anchor'] or len(ready['anchor']) != 3 or ready['sources'] != 4
                or (ready['sourceMain'], ready['targetMain']) != (source_main, target_main)
                or (ready['sourceChannels'], ready['targetChannels']) != expected_routes
                or tower and ready['sourceHeight'] != source_channel
                or ready['fixtureReadyFormationRevision'] <= 0
                or ready['fixtureReadyFormationRevision'] != client['fixtureReadyFormationRevision']
                or any(tuple(row[key] for key in count_keys) != sizes or row['turned'] != 0 for row in (ready, execution))
                or ready['changed'] != swapped or execution['changed'] != swapped
                or tuple(client[key] for key in ('added', 'removed', 'swapped', 'turned')) != (added, removed, swapped, 0)
                or arm['targetRevision'] <= 0 or client['targetRevision'] != arm['targetRevision']
                or execution['request'] != client['request'] or client['phase'] != phase
                or client['accepted'] is not execution['accepted'] or client['placed'] != arm['terminalPlaced']
                or client['sourceCells'] != source_cells or client['targetCells'] != target_cells
                or client['materialReview']['required'] != added + swapped
                or client['materialReview']['recovered'] <= 0 or client['materialReview']['destination'] != destination
                or client['beginsBeforeConfirm'] != 0
                or client['previewCanceledBeforeBegin'] is not True
                or execution['exactMaterialLedger'] is not True or execution['nativeRecoveryClear'] is not True):
            raise ValueError(f'Topology arm {number} public confirmation or independent cell counts disagree')
        witness_requests = verify_topology_versions(arm)
        if requests.intersection(witness_requests):
            raise ValueError(f'Topology arm {number} reused a native request from an earlier arm')
        requests.update(witness_requests)
        if outcome == 'complete':
            if (phase != 'COMPLETE' or arm['terminalPlaced'] != added + removed + swapped
                    or execution['committedRemovals'] != removed + swapped
                    or execution['committedTargets'] != added + swapped
                    or execution['actualPaidItems'] != added + swapped or execution['actualRecoveredItems'] <= 0
                    or execution['paidBeforeFirstOperation'] is not True or execution['accepted'] is not True
                    or arm['nativeReformed'] is not True or arm['formationRevisionAfter'] <= 0
                    or arm['reformedMain'] != target_main or arm['reformedChannels'] != expected_routes[1]
                    or not 0 < execution['prepaidObservedNanos'] <= execution['firstWriteNanos']
                           <= execution['lastWriteNanos']
                    or arm['retained']['neighborIntact'] is not True):
                raise ValueError(f'Topology arm {number} execution, material ledger or natural formation differs')
            if action == 'shape-tower':
                retained = arm['retained']
                if ((retained['sourceHeight'], retained['targetHeight'], retained['retainedOutputHatches'],
                     retained['retainedLowerWater'], retained['retainedUpperWater']) != (4, 3, 2, 173, 239)
                        or not 0 < execution['lastRemoveNanos'] < execution['firstInstallNanos']):
                    raise ValueError('Distillation Tower dependency ordering or retained layer output contents differ')
            else:
                ports = {row['role']: row['amount'] for row in arm['retained']['retainedPorts']}
                if ports != {'fluidInput': 173, 'fluidOutput': 239, 'itemInput': 7, 'itemOutput': 11}:
                    raise ValueError('Center native ports did not retain their contents')
                if previous and (previous['sourceWitnesses']['reformed']['geometry']
                                 != arm['sourceWitnesses']['ready']['geometry']
                                 or previous['ready']['anchor'] != ready['anchor']
                                 or previous['retained'] != arm['retained']):
                    raise ValueError('The return trip changed the reformed original Center or its retained ports')
                previous = arm
        else:
            cancelled = outcome == 'cancel-after-harvest'
            if (phase not in (('STOPPED',) if cancelled else ('REFUSED', 'STOPPED'))
                    or arm['terminalPlaced'] != int(cancelled) or execution['committedRemovals'] != int(cancelled)
                    or execution['committedTargets'] or execution['actualPaidItems']
                    or (execution['actualRecoveredItems'] > 0) != cancelled or execution['firstInstallNanos']
                    or execution['nativeCancelRequested'] is not cancelled or arm['nativeReformed'] is not False
                    or bool(execution.get('cancelBoundary')) != cancelled
                    or (outcome != 'blocked-add' and execution['paidBeforeFirstOperation'] is not cancelled)
                    or execution['obstructionIntact'] is not (outcome == 'blocked-add')):
                raise ValueError(f'Distillation Tower refusal/cancellation wrote or charged unexpectedly in {outcome}')
        clients.append(client)
    return clients


def verify_topology_versions(arm):
    client, ready = arm['client'], arm['ready']
    sources = arm['sourceWitnesses']
    initial, observed, prepared, begin = (sources[key] for key in ('ready', 'observed', 'prepared', 'begin'))
    admitted, reformed = sources.get('admitted'), sources.get('reformed')
    stages = (initial, observed, prepared, begin) + ((admitted,) if admitted else ())
    requests = {observed['request'], prepared['request'], begin['request']}
    if (len(requests) != 3 or initial['formationRevision'] != ready['fixtureReadyFormationRevision']
            or any(stage['formationRevision'] <= 0 or stage['geometry'] != initial['geometry'] for stage in stages)
            or not 0 < initial['sampledNanos'] <= arm['readyNanos'] <= observed['sampledNanos']
                   <= prepared['sampledNanos'] <= begin['sampledNanos']
            or not 0 < observed['sequence'] < prepared['sequence'] < begin['sequence']
            or not 0 < observed['targetRevision'] < prepared['targetRevision'] == begin['targetRevision']
                   == client['targetRevision'] == arm['targetRevision']
            or (observed['request'], observed['sequence'], observed['targetRevision'], observed['packetFormationRevision'])
               != (client['observationRequest'], client['observationSequence'],
                   client['observationTargetRevision'], client['observedFormationRevision'])
            or observed['packetFormationRevision'] != observed['formationRevision']
            or (prepared['request'], prepared['sequence'], prepared['packetFormationRevision'])
               != (client['prepareRequest'], client['prepareSequence'], client['preparedPacketFormationRevision'])
            or prepared['packetFormationRevision'] <= 0
            or begin['packetFormationRevision'] != prepared['packetFormationRevision']
            or (begin['request'], begin['sequence']) != (client['request'], client['beginSequence'])
            or (admitted is not None) != client['accepted']):
        raise ValueError('The native opening, preparation, confirmation or source geometry disagrees')
    if admitted and (admitted['request'] != begin['request'] or admitted['sequence'] != begin['sequence']
            or admitted['targetRevision'] != begin['targetRevision']
            or admitted['sampledNanos'] < begin['sampledNanos']):
        raise ValueError('Real native acceptance did not match the confirmed target')
    execution = arm['execution']
    if execution['firstWriteNanos'] and (admitted is None
            or not admitted['sampledNanos'] <= execution['prepaidObservedNanos'] <= execution['firstWriteNanos']):
        raise ValueError('The first world write preceded matching native acceptance or payment')
    if arm['nativeReformed']:
        verified, sampling = sources['verifiedAfterAudit'], arm['formationSampling']
        post_write = sources['reformedAfterLastWrite']
        if (admitted is None or reformed is None
                or reformed['formationRevision'] != arm['formationRevisionAfter']
                or reformed['formationRevision'] == admitted['formationRevision']
                or reformed['geometry'] == admitted['geometry'] or reformed['geometry'] != verified['geometry']
                or post_write['geometry'] != verified['geometry']
                or not 0 < execution['firstWriteNanos'] <= sampling['firstCheckNanos']
                           <= reformed['sampledNanos'] == arm['nativeFormedNanos'] <= post_write['sampledNanos']
                or not execution['lastWriteNanos'] < sampling['matchingCheckNanos']
                           <= post_write['sampledNanos'] == arm['nativeFormedAfterLastWriteNanos']
                           <= verified['sampledNanos']
                or sampling['samples'] <= 0
                or (sampling['samples'] > 1) != (sampling['maxIntervalNanos'] > 0)):
            raise ValueError('The final native geometry did not follow the admitted source and its world writes')
    elif reformed is not None:
        raise ValueError('A refused or stopped target was reported as reformed')
    wire = client['wire']
    for stage, command, phase in ((observed, 3, 'CAPABLE'), (prepared, 4, 'CAPABLE'),
                                  (begin, 0, client['phase'])):
        key = stage['request']
        if (sum(event.get('direction') == 'C2S' and event.get('request') == key
                and event.get('nativeCommand') == command for event in wire) != 1
                or not any(event.get('direction') == 'S2C' and event.get('request') == key
                           and event.get('sequence') == stage['sequence'] and event.get('phase') == phase
                           and (phase != 'CAPABLE' or event.get('serverObservation', {}).get('targetRevision')
                                == stage['targetRevision'])
                           for event in wire)):
            raise ValueError('The client did not observe the actual native request and matching reply')
    if admitted and not any(event.get('direction') == 'S2C' and event.get('request') == begin['request']
                            and event.get('sequence') == begin['sequence'] and event.get('phase') == 'ACCEPTED'
                            for event in wire):
        raise ValueError('The native admission was not seen on the client connection')
    return requests


def verify_formed_action(receipt, run, action):
    if action in FORMED_TOPOLOGY_ACTIONS:
        return verify_formed_topology(receipt, run, action)
    if action in FORMED_DEMOLITION_ACTIONS:
        return verify_formed_demolition(receipt, run, action)
    observed = receipt['samples'][0]['coldOpen']
    fixture, client = observed['setup'], observed['client']
    if (fixture['action'] != action or client['action'] != action or not valid_run(client, run)
            or fixture['actor'] != client_qa.ACTOR_UUID or client['actor'] != fixture['actor']
            or client['anchor'] != fixture['anchor'] or not client['passed']
            or (action == 'cold-unformed' and observed['observations'])
            or (action != 'cold-unformed' and not observed['observations'])
            or observed['acceptedJobs'] or fixture['reloadedNativeTile'] == (action == 'cold-unformed')
            or (action != 'cold-unformed' and observed['readyAfterReloadNanos'] <= 0)):
        raise ValueError('Cold opening, native state or actor mismatch')
    if action == 'cold-unformed':
        visit, = client['visits']
        if visit.get('nativeProbeCount') != 0 or visit.get('nativePrepareCount') != 0 or not visit['passed']:
            raise ValueError('Unformed controller opening triggered server structure validation')
    if action == 'cold':
        if (client['expectedVisits'] != 4 or client['correctVisits'] != 4 or len(client['visits']) != 4
                or not client['nativeRightClick'] or not client['screenDismissed'] or client['businessBegins']
                or client['worldProjectionDraws'] or client['sourceMain'] != 6 or client['sourceSectors'] != 6
                or client['expectedCells'] != FULL_CELLS['center-full']):
            raise ValueError('Cold regression lost an actual visit, exact six-sector source or the read-only scope')
        requests = set()
        for visit in client['visits']:
            probes = [event['request'] for event in visit['wire']
                      if event.get('direction') == 'C2S' and event.get('nativeCommand') == 3]
            first = visit['firstNonEmptyModel']
            if (len(probes) != 1 or probes[0] in requests or not visit['passed'] or not visit['confirmedObservation']
                    or visit['nativePrepareCount'] or visit['worldProjectionDraws']
                    or 'firstWrongModel' in visit or 'firstWrongUnderTutorial' in visit
                    or not first['expectedLayout'] or first['modelCells'] != FULL_CELLS['center-full']
                    or (first['main'], first['sectors']) != (6, 6)
                    or not any(frame.get('rendererComplete') and frame['submittedCells'] == FULL_CELLS['center-full']
                               for frame in visit['models'])
                    or visit['measuredIntervals'] <= 0
                    or not 0 < visit['frameIntervalP95Nanos'] <= visit['frameIntervalMaxNanos']
                    or not 0 < visit['rightClickToWindowNanos'] < visit['rightClickToCompleteNanos']):
                raise ValueError('A cold right click missed its native proof, first valid model, full draw or timing')
            requests.add(probes[0])
        if not requests <= {row['request'] for row in observed['observations']}:
            raise ValueError('A cold probe did not match an actual server observation')
    return client


def verify_topology_client_frames(output, clients):
    for number, client in enumerate(clients, start=1):
        if client != host.read(output / f'client-{number}.json') or client['worldProjectionDraws'] != 0:
            raise ValueError('Topology client and server receipts or world projection draw count differ')
        required = {'formed-source', 'complete-target', 'cancel-materials', 'returned-from-materials',
                    'confirm-materials'}
        tower = client['action'] == 'shape-tower'
        if tower:
            required.add('inherited-height-options')
        if client['added']:
            required.update(('native_add', 'added-candidates'))
        if client['removed']:
            required.add('native_remove')
        if client['swapped'] + client['turned']:
            required.add('native_change')
        clicked = {item['targetKey'] for item in client['inputs']
                   if item.get('widgetEnabled') is True and item.get('targetInActualHovering') is True
                   and item.get('pressPreConsumed') is False and item.get('pressHandled') is True
                   and item.get('drawPost', 0) > 0}
        if (not {'control.1721', 'control.60', 'materials.control.54', 'materials.control.55'} <= clicked
                or not any(key.startswith('config.capability.row.') for key in clicked)
                or not any(key.startswith('config.option.row.') or key == 'config.option.value' for key in clicked)):
            raise ValueError(f'Topology arm {number} did not click the rendered replacement, option and material controls')
        frames = client['frames']
        if set(frames) != required:
            raise ValueError(f'Topology arm {number} has missing or unexpected presented workbench frames')
        if any(frame['drawPost'] <= 0 or frame['image'] != f"gtmb-{client['action']}-{number}-{key}.png"
               or not (output / 'screenshots' / frame['image']).is_file() for key, frame in frames.items()):
            raise ValueError(f'Topology arm {number} did not preserve all matching client screenshots')
        source, target = frames['formed-source'], frames['complete-target']
        caption_counts = {'complete-target': client['targetCells'], 'native_remove': client['removed'],
                          'native_add': client['added'], 'native_change': client['swapped'] + client['turned']}
        if any(frames[key]['viewportCount'] != count or str(count) not in frames[key]['viewportCaption']
               for key, count in caption_counts.items() if key in frames):
            raise ValueError(f'Topology arm {number} showed a different viewport count from its native delta')
        diff = {key: client[key] for key in ('sourceCells', 'targetCells', 'added', 'removed')}
        diff['changed'] = client['swapped'] + client['turned']
        draw_request = target['prepareRequest']
        if (target['drawnDifference'] != diff
                or not any(event.get('direction') == 'C2S' and event.get('nativeCommand') == 4
                           and event.get('request') == draw_request for event in client['wire'])
                or not any(event.get('direction') == 'S2C' and event.get('phase') == 'CAPABLE'
                           and event.get('request') == draw_request and event.get('serverObservation', {}).get('targetRevision')
                               == client['targetRevision'] for event in client['wire'])):
            raise ValueError(f'Topology arm {number} drew a different full target than the actual preparation')
        if (source['observationRequest'] != client['observationRequest']
                or source['formationRevision'] != client['observedFormationRevision']
                or target['targetRevision'] != client['targetRevision'] or target['fullReplacement'] is not True
                or target['cells'] != client['sourceCells'] + client['added']
                or not client['targetCells'] <= target['submittedCells'] <= target['cells']):
            raise ValueError(f'Topology arm {number} complete target draw counts disagree')
        if tower:
            pieces = [{'name': 'base' if y == 0 else 'layer', 'offset': [1, y, 0]} for y in range(4)]
            source_layers, options = source['visibleLayers'], frames['inherited-height-options']
            visible = source_layers['solidCells']
            if (source['nativePieces'] != pieces or source_layers['relativeY'] != [0, 1, 2, 3]
                    or len(visible) != 4 or visible[0] != 9 or visible[3] != 9
                    or any(cells not in (8, 9) for cells in visible[1:3])
                    or source['submittedCells'] != sum(visible) or source['bodyMaterial'] is not True
                    or target['targetLayers'] != {'relativeY': [0, 1, 2], 'solidCells': [9, 8, 9]}
                    or options['heightSignalUnset'] is not True or options['firstExplicitHeight'] != 3
                    or not options['heightOptionLabel']):
                raise ValueError(f'Tower arm {number} did not inherit the naturally checked floors or select native 3')
        elif source['cells'] != client['sourceCells'] or source['submittedCells'] != client['sourceCells']:
            raise ValueError(f'Center arm {number} did not render the exact native source')


def server_settings(root, world, protected_run=None, peaceful=False):
    values = host.properties(root / 'server.properties')
    values.update({'level-name': world.name, 'level-type': 'FLAT', 'level-seed': '61312138', 'online-mode': 'false',
                   'server-ip': '127.0.0.1', 'enable-query': 'false', 'enable-rcon': 'false',
                   'op-permission-level': '2', 'white-list': 'true', 'spawn-protection': '2' if protected_run else '0'})
    if peaceful:
        values['difficulty'] = '0'
    # Vanilla enables spawn protection only with a non-empty operator list. The tested player stays non-operator.
    operators = [{'uuid': str(uuid.uuid5(uuid.UUID(protected_run), 'unconnected-spawn-owner')),
                  'name': 'GtmbSpawnOwner', 'level': 1}] if protected_run else []
    files = {'server.properties': ('\n'.join(k + '=' + v for k, v in values.items()) + '\n').encode(),
             'ops.json': json.dumps(operators).encode(), 'whitelist.json': json.dumps([{'uuid': client_qa.ACTOR_UUID,
                                                              'name': client_qa.ACTOR}]).encode()}
    for name, absent in (('usercache.json', b'[]'), ('usernamecache.json', b'{}')):
        path = root / name
        files[name] = path.read_bytes() if path.is_file() else absent
    return files


def managed_files_restored(settings_receipt, config_receipt, jars_receipt):
    return (host.read(settings_receipt / 'settings-recovery/restoration.json').get('restored') is True
            and host.read(config_receipt / 'prepare-configs/inventory.json').get('state') == 'RESTORED'
            and host.read(jars_receipt / 'jar-recovery.json').get('state') == 'RESTORED')


def stop_requested(work, run):
    marker = work / 'stop.json'
    if marker.is_file():
        if not valid_run(host.read(marker), run):
            raise ValueError('Remote stop request does not own this run')
        return True
    return False


def run_server(work, run):
    """Linux user job. Own the server and restore it before issuing the final receipt."""
    work = host.unredirected(work)
    if work.name != str(uuid.UUID(run)) or work.parent.name != 'runs':
        raise ValueError('Expected the exact registered run directory')
    output = work / 'server'
    output.mkdir(exist_ok=False)
    result = {'runId': run, 'startedAt': host.stamp(), 'status': 'FAIL', 'cleanup': {}}
    cleanup = result['cleanup']
    process = world = lock = None
    profile_scope = ExitStack()

    def active():
        return process is not None and process.poll() is None

    try:
        job = host.read(work / 'job.json')
        if (not valid_run(job, run) or type(job['timeout']) is not int or not 1 <= job['timeout'] <= 3600
                or type(job['cancelAfterOne']) is not bool
                or type(job['previewOnly']) is not bool or type(job['meshDiagnostics']) is not bool
                or job['scenario'] is not None and job['scenario'] not in (*FULL_CELLS, CARRIED, CARRIED_CENTER, CARRIED_QUICK,
                                                                            ASSEMBLY_AREA, DEV10)
                or job.get('assembly') not in (None, 'on', 'off', 'baseline')
                or type(job.get('protectGtsr', False)) is not bool
                or job.get('assembly') and (not job['scenario'] or job['previewOnly'])
                or job['scenario'] in (CARRIED_CENTER, CARRIED_QUICK) and job.get('assembly') is not None
                or job['scenario'] in (ASSEMBLY_AREA, DEV10) and job.get('assembly') not in ('on', 'off')
                or job['scenario'] in (CARRIED, CARRIED_CENTER, CARRIED_QUICK, ASSEMBLY_AREA, DEV10) and job['previewOnly']
                or job['previewOnly'] and not job['scenario']
                or job['scenario'] and job['cancelAfterOne'] or job['meshDiagnostics'] and not job['previewOnly']
                or 'formedAction' not in job or job['formedAction'] not in (
                    None, *FORMED_TOPOLOGY_ACTIONS, 'cold-baseline', 'cold', 'cold-one', 'cold-unformed', *FORMED_DEMOLITION_ACTIONS)
                or job['formedAction'] and (job['scenario'] != 'center-full' or job['previewOnly'])
                or protect_gtsr(job) and (type(job.get('formedCenterProfileSHA256')) is not str
                    or not re.fullmatch(r'[0-9a-f]{64}', job.get('formedCenterProfileSHA256', '')))
                or host.sha(work / HELPER) != job['helperSHA256']):
            raise ValueError('Remote run, deadline or helper hash mismatch')
        if protect_gtsr(job):
            result['formedCenterProfile'] = profile_scope.enter_context(
                use_formed_center_profile(work, run, job['formedCenterProfileSHA256'], cleanup))
        instance = host.registered(host.REGISTRY, MODULE)
        root = instance['_path']
        baseline_world = host.server_world(instance)
        if host.recovery_pending(instance):
            raise RuntimeError('Linux GTMB instance has pending recovery')
        java = host.require_java26(instance['server_java'])
        host.require_memory()
        artifacts = host.bundle_artifacts(work / 'bundle.json', MODULE)
        candidate = next(row for row in artifacts if row['modId'] == MODULE)
        properties_path = root / 'server.properties'
        port = int(host.properties(properties_path)['server-port'])
        survival_demolish = job['formedAction'] == 'survival-demolish'
        result.update(instance=str(root), candidateSHA256=candidate['sha256'])
        host.write(output / 'owner.json', {'runId': run, 'module': MODULE})
        with host.lease(root, run, output, active) as (owner, lock):
            original_properties_sha = host.sha(properties_path) if survival_demolish else None
            config_entries = None
            try:
                if stop_requested(work, run):
                    raise RuntimeError('Owned server cancelled before startup')
                detailed = job['scenario'] is None or job['meshDiagnostics'] or job['formedAction'] in FORMED_TOPOLOGY_ACTIONS
                config_entries = list(server_configs(root, detailed, protect_gtsr(job), job.get('assembly')))
                world = client_qa.create_world(root, run)
                with ExitStack() as stack:
                    stack.enter_context(preparation.prepared(root, config_entries, run, output, active))
                    protected_run = run if job['scenario'] == CARRIED else None
                    peaceful = job['scenario'] == DEV10 or survival_demolish
                    stack.enter_context(settings(root, server_settings(root, world, protected_run, peaceful),
                                                 output, active))
                    if survival_demolish:
                        configured = host.properties(properties_path)
                        if (configured.get('difficulty') != '0' or configured.get('gamemode', '0') != '0'
                                or configured.get('level-name') != world.name):
                            raise RuntimeError('Expected peaceful survival inside the owned demolition world')
                        result['worldSettings'] = {
                            'difficulty': 0,
                            'gamemode': 0,
                            'registeredPropertiesSHA256': original_properties_sha,
                            'stagedPropertiesSHA256': host.sha(properties_path),
                        }
                    stack.enter_context(host.installed(root, artifacts, output / 'server-jars', extra_alive=active))
                    helper = host.unredirected(root / 'mods' / HELPER)
                    with helper.open('xb') as target:
                        stack.callback(remove_helper, helper, job['helperSHA256'], active)
                        with (work / HELPER).open('rb') as source:
                            shutil.copyfileobj(source, target)
                    console = stack.enter_context((output / 'server-console.log').open('wb'))
                    process = subprocess.Popen(
                        [str(java), '-Xms1G', '-Xmx4G', '-Djava.awt.headless=true',
                         *fixture_flags(run, output, job),
                         '-Dmiaotest.host.environment=true', '-Dmiaotest.host.worldPath=' + str(world),
                         '@java9args.txt', '-jar', 'lwjgl3ify-forgePatches.jar', 'nogui'],
                        cwd=root, stdin=subprocess.PIPE, stdout=console, stderr=subprocess.STDOUT)
                    stack.callback(stop_server, process, cleanup)
                    owner['child'] = host.identity(process.pid)
                    host.write(lock, owner)
                    until = time.monotonic() + job['timeout']
                    while active() and time.monotonic() < until and not stop_requested(work, run):
                        environment = output / 'environment.json'
                        if environment.is_file() and host.read(environment).get('policyOwnsWorld') is True:
                            if 'Done (' in (output / 'server-console.log').read_text(encoding='utf-8', errors='replace'):
                                break
                        time.sleep(.4)
                    else:
                        raise RuntimeError('Owned Linux GTMB server failed to initialize')
                    ready = {'runId': run, 'port': port, 'identity': owner['child'],
                             'instance': str(root), 'candidateSHA256': candidate['sha256']}
                    if protect_gtsr(job):
                        ready['formedCenterProfile'] = result['formedCenterProfile']
                    host.write(output / 'ready.json', ready)
                    until = time.monotonic() + job['timeout']
                    while active() and time.monotonic() < until and not stop_requested(work, run):
                        time.sleep(.4)
                    if not active() or not stop_requested(work, run):
                        raise RuntimeError('Owned Linux GTMB server exited or its client deadline expired')
                if protect_gtsr(job):
                    report_server_gtsr_recovery(cleanup, root, config_entries, output)
                    if 'gtsrConfigurationsRestored' not in cleanup:
                        raise RuntimeError('Linux GTSR configuration recovery proof is missing')
                native = output / 'server-result.json'
                receipt = host.read(native) if native.is_file() else {}
                environment = host.read(output / 'environment.json')
                if (not valid_run(receipt, run) or receipt.get('actor') != client_qa.ACTOR_UUID
                        or receipt.get('restored') is not True or cleanup.get('forced')
                        or cleanup.get('exitCode') != 0 or environment.get('policyOwnsWorld') is not True
                        or environment.get('serverStopped') is not True or environment.get('registered') is not False
                        or host.server_world(instance) != baseline_world or host.recovery_pending(instance)
                        or not managed_files_restored(output, output, output / 'server-jars')
                        or (root / 'mods' / HELPER).exists()):
                    raise RuntimeError('Linux GTMB native recovery or server shutdown is incomplete')
                if survival_demolish:
                    cleanup['serverPropertiesRestored'] = host.sha(properties_path) == original_properties_sha
                    if not cleanup['serverPropertiesRestored']:
                        raise RuntimeError('Registered server.properties was not restored after survival demolition')
                client_qa.delete_world(world, root, run)
                cleanup.update(worldDeleted=True, managedFilesRestored=True, actorRestored=True)
                if (receipt.get('passed') is not True
                        or receipt.get('artifact', {}).get('jarSha256') != candidate['sha256']):
                    raise RuntimeError('Linux GTMB business or artifact assertions failed')
                if job['previewOnly']:
                    verify_preview(receipt, run, job['scenario'], job['meshDiagnostics'])
                elif job['scenario'] and job['scenario'] not in (ASSEMBLY_AREA, DEV10):
                    verify_paid(receipt, run, job['scenario'], job.get('formedAction'))
                    if job.get('formedAction'):
                        verify_formed_action(receipt, run, job['formedAction'])
                if job.get('assembly') in ('on', 'off'):
                    verify_assembly(receipt, host.read(output / 'client-90.json'), job['assembly'])
                result['status'] = 'PASS'
            finally:
                if (protect_gtsr(job) and config_entries is not None
                        and 'gtsrConfigurationsRestored' not in cleanup):
                    try:
                        report_server_gtsr_recovery(cleanup, root, config_entries, output)
                    except (OSError, RuntimeError, ValueError, KeyError) as recovery_error:
                        cleanup['gtsrConfigurationRecoveryError'] = str(recovery_error)
                if world is not None and world.exists():
                    if not active() and not list(output.glob('actor-*.snbt')) and not host.recovery_pending(instance):
                        client_qa.delete_world(world, root, run)
                        cleanup['worldDeleted'] = True
                    else:
                        host.write(root / '.testlab-host/business-recovery-pending.json',
                                   {'runId': run, 'world': str(world), 'evidence': str(output)})
                        cleanup['worldRetained'] = True
    except (OSError, RuntimeError, ValueError, KeyError) as error:
        result['error'] = str(error)
    finally:
        try:
            profile_scope.close()
            if result.get('formedCenterProfile') and cleanup.get('registeredGtmbProfileUnchanged') is not True:
                raise RuntimeError('The registered Linux GTMB profile changed during the run')
        except (OSError, RuntimeError, ValueError, KeyError) as error:
            cleanup['registeredGtmbProfileError'] = str(error)
            result['status'] = 'FAIL'
            result.setdefault('error', str(error))
        if lock is not None:
            cleanup['leaseReleased'] = not lock.exists()
        result['finishedAt'] = host.stamp()
        host.write(output / 'report.json', result)
    return 0 if result['status'] == 'PASS' and cleanup.get('leaseReleased') else 2


def remove_helper(path, sha256, active):
    if active() or host.sha(path) != sha256:
        raise RuntimeError('Linux GTMB helper restoration lost process or file ownership')
    path.unlink()


def stop_server(process, cleanup):
    def graceful():
        process.stdin.write(b'stop\n')
        process.stdin.flush()

    cleanup['forced'] = host.stop_owned_process(process, graceful)
    cleanup['exitCode'] = process.poll()


class RemoteFixture:
    def __init__(self, remote, work, output, run):
        self.remote, self.work, self.output, self.run = remote, work, output, run
        self.server = work / 'server'

    def query(self, command):
        # Receipt queries are idempotent and stay within this run's directory.
        for attempt in range(3):
            try:
                result = self.remote.ssh(command, check=False)
                if result.returncode != 255 or attempt == 2:
                    return result
            except RuntimeError as error:
                if 'SSH command timed out' not in str(error) or attempt == 2:
                    raise
            time.sleep(2)
        raise AssertionError('Unreachable receipt retry')

    def read(self, name):
        result = self.query(['cat', '--', self.server / name])
        if result.returncode == 1 and 'No such file or directory' in result.stderr:
            return None
        if result.returncode:
            raise RuntimeError('GTMB Linux receipt transport failed')
        value = json.loads(result.stdout)
        if not valid_run(value, self.run):
            raise ValueError('GTMB Linux receipt belongs to another run')
        return value

    def wait(self, name, seconds):
        until = time.monotonic() + seconds
        while time.monotonic() < until:
            value = self.read(name)
            if value is not None:
                return value
            if name != 'report.json' and (final := self.read('report.json')):
                raise RuntimeError('GTMB Linux worker ended: ' + self.remote.redact(final.get('error', final['status'])))
            time.sleep(.6)
        raise TimeoutError('No GTMB Linux receipt: ' + name)

    def publish(self, path, target):
        temporary = target.with_name('.' + target.name + '.temp')
        self.remote.upload(path, temporary)
        self.remote.ssh(['mv', '--', temporary, target])

    def synchronize(self, sent):
        listing = self.query(['ls', '-1', '--', self.server])
        if listing.returncode:
            raise RuntimeError('GTMB Linux receipt directory query failed: ' + self.remote.redact(listing.stderr))
        for name in listing.stdout.splitlines():
            if SERVER_FILE.fullmatch(name) and not (self.output / name).exists():
                value = self.read(name)
                if value is not None:
                    host.write(self.output / name, value)
        for item in self.output.iterdir():
            if CLIENT_FILE.fullmatch(item.name) and item.name not in sent:
                if not valid_run(host.read(item), self.run):
                    raise ValueError('GTMB Linux client receipt belongs to another run')
                self.publish(item, self.server / item.name)
                sent.add(item.name)


def run_client(args):
    if not 1 <= args.timeout <= 3600:
        raise ValueError('GTMB Linux run timeout must be 1–3600 seconds')
    remote = Remote.from_workspace(host.ROOT)
    client = host.registered(host.REGISTRY, MODULE, 'client')
    root = client['_path']
    host.require_java26(client['client_java'])
    host.require_memory()
    if host.recovery_pending(client) or (root / '.testlab-host/lease.json').exists():
        raise RuntimeError('Registered GTMB client is occupied or awaiting recovery')
    metadata = client_qa.workspace(MODULE)
    launch = host.read(metadata / 'client-launch.json')
    client_prepare.validate_launch(launch, dependencies=False)
    helper = metadata / HELPER
    helper_sha256 = host.sha(helper)
    if (helper_sha256 != host.read(metadata / 'host-helper-compile.json')['jarSHA256']
            or Path(launch['cwd']).resolve() != root):
        raise RuntimeError('Prepared client helper or instance path mismatch')
    artifacts = host.bundle_artifacts(args.bundle, MODULE)
    candidate = next(row for row in artifacts if row['modId'] == MODULE)
    if (args.scenario in FULL_CELLS or args.scenario == DEV10) and not any(row['modId'] == 'gtsr' and row['variant'] == 'normal' for row in artifacts):
        raise ValueError('Include the matching GTSR runtime for the full scenario')
    if args.scenario and not args.preview_only:
        with zipfile.ZipFile(candidate['path']) as archive:
            classes = set(archive.namelist())
            if args.scenario in (CARRIED, CARRIED_CENTER, CARRIED_QUICK) and 'com/miaokatze/gtmb/client/hologram/HologramCarriedControllerClient.class' not in classes:
                raise ValueError('Selected Testlab JAR lacks the carried controller client fixture')
            if args.assembly in ('on', 'off') and not {
                    'com/miaokatze/gtmb/hologram/HologramDedicatedAssemblyProbe.class',
                    'com/miaokatze/gtmb/client/hologram/HologramDedicatedAssemblyClient.class',
                    'com/miaokatze/gtmb/testlab/world/mixin/MixinDedicatedAssemblySound.class',
            }.issubset(classes):
                raise ValueError('Selected Testlab JAR lacks the dedicated assembly witnesses')
            if 'com/miaokatze/gtmb/testlab/costs/mixin/MixinPaidConstructionReply.class' not in classes:
                raise ValueError('Selected Testlab JAR does not include the full paid construction fixture')
            if args.formed_action in FORMED_TOPOLOGY_ACTIONS:
                needed = (
                    'com/miaokatze/gtmb/hologram/HologramDedicatedTopologyScenario.class',
                    'com/miaokatze/gtmb/client/hologram/HologramDedicatedTopologyClient.class',
                    *('com/miaokatze/gtmb/testlab/costs/mixin/MixinDedicatedTopology' + name + 'Audit.class'
                      for name in ('Begin', 'Snapshot', 'Operation', 'Harvest', 'Detached')),
                )
                if not set(needed).issubset(archive.namelist()):
                    raise ValueError('Selected Testlab JAR does not contain the dedicated native topology witnesses')
            if args.formed_action in FORMED_DEMOLITION_ACTIONS:
                prefix = 'com/miaokatze/gtmb/'
                demo = {'hologram/HologramDedicatedCenterDemolitionAudit.class',
                        'client/hologram/HologramDedicatedCenterDemolitionClient.class',
                        'testlab/costs/mixin/MixinDedicatedCenterDemolitionAudit.class',
                        'testlab/costs/mixin/MixinDedicatedCenterDemolitionSettlement.class'}
                if any(prefix + witness not in classes for witness in demo):
                    raise ValueError('Selected Testlab JAR does not include the formed center demolition witnesses')
    run = str(uuid.uuid4())
    job = {'runId': run, 'timeout': args.timeout, 'helperSHA256': helper_sha256,
           'cancelAfterOne': args.cancel_after_one, 'previewOnly': args.preview_only,
           'scenario': args.scenario, 'meshDiagnostics': args.mesh_diagnostics,
           'formedAction': args.formed_action, 'assembly': args.assembly,
           'motionTrace': getattr(args, 'motion_trace', None),
           'lightStudy': getattr(args, 'light_study', False),
           'protectGtsr': bool(any(row['modId'] == 'gtsr' for row in artifacts))}
    report = {'runId': run, 'status': 'PLANNED', 'transport': 'registered Linux loopback SSH TCP',
              'artifacts': artifacts, 'client': str(root), 'actor': client_qa.ACTOR_UUID, 'heapMiB': 4096,
              'cancelAfterOne': args.cancel_after_one, 'previewOnly': args.preview_only,
              'scenario': args.scenario, 'meshDiagnostics': args.mesh_diagnostics,
              'formedAction': args.formed_action, 'assembly': args.assembly}
    if protect_gtsr(job):
        profile = host.unredirected(Path(__file__).with_name('profile.py'))
        job['formedCenterProfileSHA256'] = host.sha(profile)
        report['formedCenterProfileSHA256'] = job['formedCenterProfileSHA256']
    if args.scenario:
        report['coldOpenDisplay' if args.preview_only else 'constructionDisplay'] = {'frameLimit': 30, 'width': 1280, 'height': 720, 'fullscreen': False}
    if args.scenario in (CARRIED, CARRIED_CENTER, CARRIED_QUICK, ASSEMBLY_AREA, DEV10) or args.assembly:
        report['windowsAvailableMiB'] = host.require_memory() // 1048576
        report['linuxReadiness'] = carried_server_readiness(remote)
    if args.scenario == DEV10:
        with zipfile.ZipFile(candidate['path']) as jar:
            if 'gtmb-testlab/dev10-south.json.gz' not in jar.namelist():
                raise ValueError('This candidate lacks the pinned native dev10 fixture')
        report['constructionDisplay'].update(width=960,height=450,verticalFov=62)
        report['captureMovie'] = bool(args.movie)
        if args.movie_audio_reference and not args.movie_audio_reference.is_file():
            raise ValueError('Approved score manifest is missing')
        if args.movie and (not args.movie.is_file() or not args.movie_reference.is_dir()):
            raise ValueError('Movie capture requires ffmpeg and the dev10 reference directory')
    if not args.execute:
        print(json.dumps(report, indent=2, ensure_ascii=False))
        return 0
    output = args.evidence.resolve() / run
    output.mkdir(parents=True, exist_ok=False)
    host.write(output / 'owner.json', {'runId': run, 'module': MODULE})
    host.write(output / 'job.json', job)
    host.write(output / 'plan.json', report)
    work = remote.root / 'runs' / run
    fixture = RemoteFixture(remote, work, output, run)
    started = False
    process = lock = None
    cleanup = report['cleanup'] = {}

    def active():
        return process is not None and process.poll() is None

    def stop_client():
        cleanup['clientForced'] = host.stop_owned_process(
            process, lambda: host.write(output / 'stop.json', {'runId': run}), timeout=30)

    try:
        remote.ssh(['mkdir', '-m', '700', '--', work])
        if protect_gtsr(job):
            remote.upload(profile, work / FORMED_CENTER_PROFILE_FILE)
        stage_bundle(remote, work, args.bundle, MODULE)
        remote.upload(helper, work / HELPER)
        remote.upload(Path(__file__).resolve(), work / Path(__file__).name)
        remote.upload(output / 'job.json', work / 'job.json')
        unit = 'codegt-testlab-gtmb-' + run
        report['unit'] = unit
        started = True
        remote.start_job(unit, ['python3', '-B', work / Path(__file__).name, '--work', work, '--run-id', run],
                         runtime=args.timeout * 2 + 180)
        ready = fixture.wait('ready.json', args.timeout + 10)
        if (ready.get('candidateSHA256') != candidate['sha256']
                or ready.get('instance') != str(remote.code / 'Testlab/instances/GTMB/服务端')
                or not ready.get('identity', {}).get('pid')):
            raise ValueError('GTMB Linux server did not prove the registered instance and artifact')
        if protect_gtsr(job):
            deployed = ready.get('formedCenterProfile', {})
            if (deployed.get('sha256') != job['formedCenterProfileSHA256']
                    or deployed.get('preparationVerified') is not True or deployed.get('scopedToRun') is not True):
                raise ValueError('Linux GTMB profile SHA-256 or shared preparation was not verified')
            report['linuxFormedCenterProfile'] = deployed
        with ExitStack() as stack:
            owner, lock = stack.enter_context(host.lease(root, run, output, active))
            settings_file = root / 'options.txt'
            original = settings_file.read_bytes() if settings_file.is_file() else b''
            configs = preparation.changes(root, MODULE, client=True)
            if args.scenario in (CARRIED, CARRIED_CENTER, CARRIED_QUICK, ASSEMBLY_AREA, DEV10) or args.assembly:
                splash = root / 'config/Betterloadingscreen/betterloadingscreen.cfg'
                if splash.is_file():
                    configs.append(dict(path=str(splash), module=MODULE, category='general',
                                        properties={'threadedRendering': ('B', 'false')},
                                        originalSHA256=host.sha(splash),
                                        reason='Avoid the confirmed BLS and Angelica shared-context startup deadlock'))
            if args.assembly in ('on', 'off'):
                configs.append(animation_config(root, args.assembly))
            if protect_gtsr(job):
                configs.extend(list(server_configs(root, formed_action=True))[-len(FORMED_CENTER_GTSR_CONFIGS):])
            if args.scenario:
                original = b'\n'.join(line for line in original.splitlines() if line.partition(b':')[0] != b'maxFps')
                original += b'\nmaxFps:30\n'
                diagnostics = next(entry for entry in configs if Path(entry['path']).name == 'gtmb-diagnostics.cfg')
                diagnostics.pop('kind', None)
                diagnostics.update(category='diagnostics', properties={'detailedCheckpoints': (
                    'B', 'true' if args.mesh_diagnostics or args.formed_action in FORMED_TOPOLOGY_ACTIONS else 'false')})
            if args.scenario == CARRIED_QUICK:
                guide = next(entry for entry in configs if entry.get('kind') == 'gtmb-guide-seen')
                guide['properties']['placement.carried.skipConfirmation'] = 'false'
            stack.enter_context(preparation.prepared(root, configs, run, output / 'client-config', active))
            stack.enter_context(host.installed(root, artifacts, output / 'client-jars', extra_alive=active))
            custom = {'fullscreen':'false', 'pauseOnLostFocus':'false', 'soundCategory_master':'1.0' if args.movie else '0.0',
                      'renderDistance':'8' if args.scenario==DEV10 else '3'}
            if args.scenario==DEV10:
                custom.update(viewBobbing='false',fov='-0.2',soundCategory_music='0.0',
                              soundCategory_weather='0.0',soundCategory_ambient='0.0',soundCategory_block='1.0',
                              soundCategory_player='0.0',soundCategory_neutral='0.0',soundCategory_hostile='0.0',soundCategory_record='0.0',soundCategory_master='1.0' if args.movie else '0.0')
            original = b'\n'.join(line for line in original.splitlines()
                                  if line.partition(b':')[0].decode('ascii','ignore') not in custom)
            options = original + b'\n' + ''.join(k+':'+v+'\n' for k,v in custom.items()).encode('ascii')
            stack.enter_context(settings(root, {'options.txt': options},
                                         output / 'client-settings', active))
            if args.movie:
                applied = dict(line.split(':',1) for line in settings_file.read_text(encoding='utf-8').splitlines()
                               if line.startswith('soundCategory_') and ':' in line)
                expected_mix = {k:v for k,v in custom.items() if k.startswith('soundCategory_')}
                if any(applied.get(k)!=v for k,v in expected_mix.items()):
                    raise ValueError('Isolated game sound category levels differ from the planned capture')
                report['recordedSoundCategories'] = expected_mix
                host.write(output / 'wave-routing.json', {'levels': expected_mix, 'optionsSHA256': host.sha(settings_file),
                           'backend':'wave', 'device': 'OpenAL Soft on Wave File Writer'})
            def tunnel_started(port, identity):
                report['tunnel'] = {'localPort': port, 'remotePort': ready['port'], 'process': identity}

            port = stack.enter_context(remote.forward(ready['port'], on_started=tunnel_started))
            api, desktop, startup = host.create_private_desktop('MiaoHost-gtmb-dedicated-' + run)
            stack.callback(api.CloseDesktop, desktop)
            report['privateDesktop'] = startup.lpDesktop
            command = client_qa.command_with(launch, {'--username': client_qa.ACTOR, '--uuid': client_qa.ACTOR_UUID,
                                                       '--width': '960' if args.scenario==DEV10 else '1280',
                                                       '--height': '450' if args.scenario==DEV10 else '720'})
            command = [value for value in command if not value.startswith('-Xmx')]
            command[1:1] = ['-Xmx4G', *fixture_flags(run, output, job),
                            '-Dmiaotest.host.port=' + str(port)]
            if args.mesh_diagnostics:
                command.insert(1, '-Dgtmb.testlab.coldOpenMeshDiagnostics=true')
            console = stack.enter_context((output / 'client-console.log').open('wb'))
            host.require_memory()
            from runtime_windows import owned_windows
            environment = None
            if args.movie:
                from assembly_movie import wave_environment
                environment = wave_environment(output)
                command.insert(1, '-Dgtmb.testlab.captureMovie=true')
            process = host.launch_private_desktop(command, cwd=root, startup=startup, stdout=console, env=environment)
            stack.callback(stop_client)
            owner['child'] = host.identity(process.pid)
            host.write(lock, owner)
            sent = set()
            until = time.monotonic() + args.timeout
            while active() and time.monotonic() < until:
                if 'gameWindow' not in report:
                    name = startup.lpDesktop.rsplit('\\',1)[-1]
                    windows = owned_windows(name, process.pid)
                    if any(w['visible'] and (w['className']=='SDL_app' or 'GLFW' in w['className'] or 'LWJGL' in w['className']) for w in windows):
                        report['gameWindow'] = dict(desktop=name,pid=process.pid,windows=windows)
                        host.write(output/'private-window.json',report['gameWindow'])
                fixture.synchronize(sent)
                time.sleep(.4 if (output / 'server-0.json').exists() else 2)
            if active():
                raise TimeoutError('GTMB Linux fixture client deadline expired')
            fixture.synchronize(sent)
            client_result = host.read(output / 'client-result.json')
            server_result = host.read(output / 'server-result.json')
            report.update(clientResult=client_result, serverResult=server_result)
            if (process.returncode != 0 or server_result.get('restored') is not True
                    or not all(result.get('passed') is True and valid_run(result, run)
                               and result.get('artifact', {}).get('jarSha256') == candidate['sha256']
                               for result in (client_result, server_result))):
                raise RuntimeError('GTMB Linux fixture business or artifact assertions failed')
            if args.movie:
                if 'gameWindow' not in report:
                    raise ValueError('The game window was not witnessed on its private desktop')
                mixer = (output/'openal.log').read_text(encoding='utf-8',errors='replace')
                devices = re.findall(r'Created device [^\n]+',mixer)
                if not devices or any('Wave File Writer' not in dev for dev in devices):
                    raise ValueError('The client did not exclusively use the Wave File Writer')
            if args.preview_only:
                sample = verify_preview(server_result, run, args.scenario, args.mesh_diagnostics)
                screenshot = output / 'screenshots/gtmb-cold-open-complete.png'
                if (sample != host.read(output / 'client-0.json') or sample['screenshot'] != screenshot.relative_to(output).as_posix()
                        or not screenshot.is_file()):
                    raise ValueError('Cold preview did not preserve the matching client receipt and complete frame')
            elif args.scenario and args.scenario not in (ASSEMBLY_AREA, DEV10):
                if verify_paid(server_result, run, args.scenario, args.formed_action) != host.read(output / 'client-0.json'):
                    raise ValueError('Full construction did not preserve its original client receipt')
                if args.scenario in (CARRIED, CARRIED_QUICK) and args.assembly is None:
                    sample, = server_result['samples']
                    second = sample['second']
                    cells = 98 if args.scenario == CARRIED_QUICK else 34
                    if (not valid_run(second, run) or not second['nativeFormed'] or second['physicalBlocks'] != cells
                            or sum(second['controllersAfter']) != 1 or sample['secondClient'] != host.read(output / 'client-1.json')
                            or sample['secondClient']['visiblePhysicalBlocks'] != cells):
                        raise ValueError('Second carried construction did not fully form and pay')
                    if args.scenario == CARRIED_QUICK:
                        if sample['shortageClient'] != host.read(output / 'client-2.json'):
                            raise ValueError('Third quick refusal does not match the local client receipt')
                        for evidence in ('quickRotatedScreenshot', 'formedScreenshot'):
                            if not (output / sample['secondClient'][evidence]).is_file():
                                raise ValueError(f'Missing quick molecular assembler photo: {evidence}')
                if args.scenario == CARRIED and not (output / 'screenshots/carried-formed.png').is_file():
                    raise ValueError('Missing screenshot from the client after native EBF formation')
                if args.formed_action:
                    observed = verify_formed_action(server_result, run, args.formed_action)
                    if args.formed_action in FORMED_TOPOLOGY_ACTIONS:
                        verify_topology_client_frames(output, observed)
                    elif observed != host.read(output / 'client-1.json'):
                        raise ValueError('Formed center evidence differs across client and server')
                    if args.formed_action == 'cold':
                        for visit in observed['visits']:
                            frame = next((row for row in visit['models'] if row.get('expectedComplete')), {})
                            if 'image' not in frame or not (output / 'screenshots' / frame['image']).is_file():
                                raise ValueError('The observed complete six-sector frame was not preserved')
                    if args.formed_action in FORMED_DEMOLITION_ACTIONS:
                        image = 'screenshots/gtmb-center-demolition-confirm.png'
                        if observed['confirmationFrame'] != image or not (output / image).is_file():
                            raise ValueError('The real formed demolition confirmation frame is missing')
            if args.assembly in ('on', 'off'):
                verify_assembly(server_result, host.read(output / 'client-90.json'), args.assembly, output)
                if job.get('motionTrace') and job['scenario'] == CARRIED and args.assembly == 'on':
                    carried_motion(server_result['assembly'], host.read(output / 'client-0.json'))
        report['status'] = 'PASS'
    except (OSError, RuntimeError, ValueError, KeyError, subprocess.SubprocessError) as error:
        report.update(status='FAIL', error=remote.redact(str(error)))
    finally:
        if 'tunnel' in report:
            cleanup['tunnelClosed'] = not host.alive(report['tunnel']['process'])
            if not cleanup['tunnelClosed']:
                report.update(status='FAIL', error=report.get('error', 'Owned GTMB SSH tunnel did not exit'))
        if lock is not None:
            cleanup['clientLeaseReleased'] = not lock.exists()
            try:
                cleanup['clientManagedFilesRestored'] = managed_files_restored(
                    output / 'client-settings', output / 'client-config', output / 'client-jars'
                ) and not host.recovery_pending(client)
            except (OSError, ValueError, KeyError):
                cleanup['clientManagedFilesRestored'] = False
            if not cleanup['clientManagedFilesRestored']:
                report.update(status='FAIL', error=report.get('error', 'GTMB client managed files did not restore'))
        if started:
            try:
                stop = output / 'stop.json'
                host.write(stop, {'runId': run})
                fixture.publish(stop, work / stop.name)
                final = fixture.wait('report.json', 120)
                host.write(output / 'linux-server-receipt.json', final)
                if not (output / 'server-result.json').is_file():
                    late_result = fixture.read('server-result.json')
                    if late_result is not None:
                        host.write(output / 'server-result.json', late_result)
                if protect_gtsr(job):
                    remote_cleanup = final.get('cleanup', {})
                    restored = remote_cleanup.get('gtsrConfigurationsRestored', {})
                    if 'registeredGtmbProfileUnchanged' in remote_cleanup:
                        cleanup['linuxRegisteredProfileUnchanged'] = remote_cleanup['registeredGtmbProfileUnchanged']
                    if 'gtsrConfigurationRecoveryState' in remote_cleanup:
                        cleanup['linuxGtsrConfigurationRecoveryState'] = remote_cleanup['gtsrConfigurationRecoveryState']
                    if set(restored) == set(FORMED_CENTER_GTSR_CONFIGS):
                        cleanup['linuxGtsrConfigurationsRestored'] = restored
                    if (final.get('status') == 'PASS'
                            and (final.get('formedCenterProfile') != report.get('linuxFormedCenterProfile')
                                 or 'linuxGtsrConfigurationsRestored' not in cleanup
                                 or cleanup.get('linuxRegisteredProfileUnchanged') is not True)):
                        raise ValueError('Linux GTMB profile or exact GTSR configuration recovery proof is missing')
                console = fixture.server / 'server-console.log'
                if final.get('status') == 'PASS' or fixture.query(['test', '-f', console]).returncode == 0:
                    remote.download(console, output / 'server-console.log')
                if (final.get('status') != 'PASS' or cleanup.get('clientForced') or not cleanup.get('clientLeaseReleased')
                        or not final.get('cleanup', {}).get('leaseReleased')
                        or not final.get('cleanup', {}).get('worldDeleted')):
                    report.update(status='FAIL', error=report.get('error', 'GTMB Linux fixture restoration failed'))
            except (OSError, RuntimeError, ValueError, KeyError) as error:
                cleanup['linuxServerCleanupError'] = remote.redact(str(error))
                report.update(status='FAIL', error=report.get('error', cleanup['linuxServerCleanupError']))
        if report.get('status') == 'PASS' and args.movie:
            host.write(output / 'capture-recovered.json', {'runId': run, 'cleanup': cleanup, 'at': host.stamp()})
            try:
                from assembly_movie import movie
                report['movies'] = movie(output, args.movie, args.movie_reference, audio_reference=args.movie_audio_reference)
            except (OSError, RuntimeError, ValueError, KeyError, subprocess.SubprocessError) as error:
                report.update(status='FAIL', error=remote.redact(str(error)))
        report['finishedAt'] = host.stamp()
        host.write(output / 'report.json', report)
    print(json.dumps({'runId': run, 'status': report['status'], 'evidence': str(output)}, ensure_ascii=False))
    return 0 if report['status'] == 'PASS' else 2


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--work', type=Path, required=True)
    parser.add_argument('--run-id', required=True)
    arguments = parser.parse_args()
    raise SystemExit(run_server(arguments.work, arguments.run_id))
