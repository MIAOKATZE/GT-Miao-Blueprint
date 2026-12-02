"""Connect the GTMB construction fixture to its registered Linux server."""
import argparse
from contextlib import ExitStack, contextmanager
from hashlib import sha256
import importlib.util
import json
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
FORMED_CENTER_GTSR_CONFIGS = ('config/gtsr/gtsr.cfg', 'config/gtsr.cfg')
FORMED_CENTER_PROFILE_FILE = 'gtmb-profile.py'
FORMED_DEMOLITION_ACTIONS = ('creative-baseline', 'creative-demolish', 'survival-demolish')


def fixture_flags(run, output, job):
    flags = ['-Dgtmb.testlab.dedicatedConstruction=true',
            '-Dmiaotest.host.actorUuid=' + client_qa.ACTOR_UUID,
            '-Dmiaotest.host.runId=' + run, '-Dmiaotest.host.receiptDir=' + str(output)]
    if job['cancelAfterOne']:
        flags.append('-Dgtmb.testlab.dedicatedCancellation=true')
    if job.get('scenario'):
        flags.append('-Dgtmb.testlab.dedicatedScenario=' + job['scenario'])
        flags.append('-Dgtmb.testlab.previewOnly=true' if job['previewOnly'] else '-Dgtmb.testlab.paidConstruction=true')
    if job.get('formedAction'):
        flags.append('-Dgtmb.testlab.formedAction=' + job['formedAction'])
    elif job.get('formedCenterPreview'):
        flags.append('-Dgtmb.testlab.dedicatedFormedCenterPreview=true')
    return flags


def valid_run(value, run):
    return value.get('runId') == run


def server_configs(root, detailed=True, formed_center_preview=False):
    for filename, category, setting in (('gtmb-testlab.cfg', 'testlab', 'enabled'),
                                        ('gtmb-diagnostics.cfg', 'diagnostics', 'detailedCheckpoints')):
        path = host.unredirected(root / 'config' / filename)
        yield {'path': str(path), 'module': MODULE, 'category': category,
               'properties': {setting: ('B', 'true' if setting == 'enabled' or detailed else 'false')},
               'originalSHA256': host.sha(path) if path.is_file() else None}
    if formed_center_preview:
        for name in FORMED_CENTER_GTSR_CONFIGS:
            path = host.unredirected(root / name)
            if (path.exists() and not path.is_file()) or (path.parent.exists() and not path.parent.is_dir()):
                raise ValueError('GTSR configuration path conflicts with another instance entry: ' + str(path))
            yield {'path': str(path), 'module': MODULE, 'kind': 'gtmb-runtime-protected',
                   'fixture': 'gtmb/center-full-formed-preview',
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
        entries = list(server_configs(root, formed_center_preview=True))[-len(FORMED_CENTER_GTSR_CONFIGS):]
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


def verify_paid(receipt, run, scenario, action=None):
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


def verify_formed_action(receipt, run, action):
    if action in FORMED_DEMOLITION_ACTIONS:
        return verify_formed_demolition(receipt, run, action)
    observed = receipt['samples'][0]['coldOpen']
    fixture, client = observed['setup'], observed['client']
    if (fixture['action'] != action or client['action'] != action or not valid_run(client, run)
            or fixture['actor'] != client_qa.ACTOR_UUID or client['actor'] != fixture['actor']
            or client['anchor'] != fixture['anchor'] or not client['passed'] or not observed['observations']
            or observed['acceptedJobs'] or fixture['reloadedNativeTile'] == (action == 'cold-unformed')
            or (action != 'cold-unformed' and observed['readyAfterReloadNanos'] <= 0)):
        raise ValueError('Cold opening, native state or actor mismatch')
    return client


def verify_formed_center_preview(receipt, run):
    paid = receipt['samples'][0]
    sample = paid['formedCenterPreview']
    client = sample['client']
    anchor = sample['anchor']
    port_fields = ('x', 'y', 'z', 'meta', 'facing', 'role')
    bound_ports = {tuple(port[key] for key in port_fields) for port in sample['knownPorts']}
    client_ports = {tuple(port[key] for key in port_fields) for port in client['knownPorts']}
    if (not valid_run(client, run) or client['actor'] != client_qa.ACTOR_UUID or client['anchor'] != anchor
            or len(anchor) != 3 or client['sourceMain'] != 6 or client['sourceSectors'] != 6
            or client['previewSectors'] != 5 or client['formationRevision'] != sample['formationRevision']
            or client['nativeRightClick'] is not True or client['nativeFormedProbe'] is not True
            or client['previewRequestBeforeInput'] != 0 or client['previewRequests'] != 1 or client['businessBegins'] != 0
            or client['ordinaryOpenGeometryPackets'] != 0 or not 0 < client['ordinaryOpenProofBytes'] <= 4096
            or client['previewDrawn'] is not True or client['screenDismissed'] is not True
            or client['defaultSixVisibleCells'] != FULL_CELLS['center-full']
            or client['serverGeometrySnapshot'] is not False or not 0 < client['nativeProofBytes'] <= 4096
            or client['confirmAvailable'] is not False or client['renderedDifferenceCells'] != 26659
            or client['previewAnchorCells'] not in (0, 1)
            or paid['paidWriteHookCalls'] <= 0 or sample['worldWrites'] != 0 or sample['acceptedJobs'] != 0
            or sample['watchedCells'] < FULL_CELLS['center-full']
            or sample['portCount'] != 4 or sample['sameFormation'] is not True
            or sample['actorAndStockUnchanged'] is not True or sample['recoveryClear'] is not True
            or client['removedCells'] != 25154 or client['addedCells'] != 1003 or client['changedCells'] != 502
            or len(client['knownPorts']) != 4 or len(bound_ports) != 4 or client_ports != bound_ports
            or client['unknownActualPorts'] != sample['portCount'] - len(client_ports)
            or client['unknownPortCandidates'] < 0
            or client['submittedPreviewCells'] != client['renderedDifferenceCells'] + client['previewAnchorCells']
            or sample['restored'] is not True):
        raise ValueError('Formed center explicit read-only preview, resource isolation or restoration differs')
    for key in ('openTiming', 'previewTiming'):
        timing = client[key]
        if not 0 < timing['windowNanos'] <= timing['firstModelNanos'] <= timing['completeNanos']:
            raise ValueError('Missing explicit input, real first model or complete frame for ' + key)
        for phase in ('BeforeModel', 'AfterModel'):
            count = timing['guiGapCount' + phase]
            percentile = timing['p95GuiFrameGap' + phase + 'Nanos']
            maximum = timing['maxGuiFrameGap' + phase + 'Nanos']
            if not (count == 0 and percentile == maximum == 0 or count > 0 and 0 < percentile <= maximum):
                raise ValueError('Missing or inconsistent frame interval for ' + key + phase)
    filters = client['filterFrames']
    expected_filters = ((1, 25154), (2, 1003), (3, 502), (0, 26659))
    if len(filters) != len(expected_filters):
        raise ValueError('Missing one or more same-screen center filter frames')
    previous_serial = 0
    for frame, (selection, cells) in zip(filters, expected_filters):
        button = frame['input']
        if (frame['filter'] != selection or frame['renderedDifferenceCells'] != cells
                or frame['anchorCells'] != client['previewAnchorCells'] or frame['nativeReadOnly'] is not True
                or frame['materialSerial'] <= previous_serial or button['targetKey'] != 'control.' + str(1726 + selection)
                or button['widgetEnabled'] is not True or button['targetInActualHovering'] is not True
                or button['pressPreConsumed'] is not False or button['pressHandled'] is not True):
            raise ValueError('Same-screen center filter controls, presentation, or read-only state differ')
        previous_serial = frame['materialSerial']
    return client


def server_settings(root, world):
    values = host.properties(root / 'server.properties')
    values.update({'level-name': world.name, 'level-type': 'FLAT', 'level-seed': '61312138', 'online-mode': 'false',
                   'server-ip': '127.0.0.1', 'enable-query': 'false', 'enable-rcon': 'false',
                   'op-permission-level': '2', 'white-list': 'true', 'spawn-protection': '0'})
    files = {'server.properties': ('\n'.join(k + '=' + v for k, v in values.items()) + '\n').encode(),
             'ops.json': b'[]', 'whitelist.json': json.dumps([{'uuid': client_qa.ACTOR_UUID,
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
                or job['scenario'] is not None and job['scenario'] not in FULL_CELLS
                or job['previewOnly'] and not job['scenario']
                or job['scenario'] and job['cancelAfterOne'] or job['meshDiagnostics'] and not job['previewOnly']
                or job.get('formedAction') not in (
                    None, 'cold-baseline', 'cold', 'cold-one', 'cold-unformed', *FORMED_DEMOLITION_ACTIONS)
                or job.get('formedAction') and not job.get('formedCenterPreview')
                or type(job.get('formedCenterPreview', False)) is not bool
                or job.get('formedCenterPreview') and (job['scenario'] != 'center-full' or job['previewOnly']
                    or type(job.get('formedCenterProfileSHA256')) is not str
                    or not re.fullmatch(r'[0-9a-f]{64}', job.get('formedCenterProfileSHA256', '')))
                or host.sha(work / HELPER) != job['helperSHA256']):
            raise ValueError('Remote run, deadline or helper hash mismatch')
        if job.get('formedCenterPreview'):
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
        port = int(host.properties(root / 'server.properties')['server-port'])
        result.update(instance=str(root), candidateSHA256=candidate['sha256'])
        host.write(output / 'owner.json', {'runId': run, 'module': MODULE})
        with host.lease(root, run, output, active) as (owner, lock):
            config_entries = None
            try:
                if stop_requested(work, run):
                    raise RuntimeError('Owned server cancelled before startup')
                detailed = job['scenario'] is None or job['meshDiagnostics']
                config_entries = list(server_configs(root, detailed, job.get('formedCenterPreview', False)))
                world = client_qa.create_world(root, run)
                with ExitStack() as stack:
                    stack.enter_context(preparation.prepared(root, config_entries, run, output, active))
                    stack.enter_context(settings(root, server_settings(root, world), output, active))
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
                    if job.get('formedCenterPreview'):
                        ready['formedCenterProfile'] = result['formedCenterProfile']
                    host.write(output / 'ready.json', ready)
                    until = time.monotonic() + job['timeout']
                    while active() and time.monotonic() < until and not stop_requested(work, run):
                        time.sleep(.4)
                    if not active() or not stop_requested(work, run):
                        raise RuntimeError('Owned Linux GTMB server exited or its client deadline expired')
                if job.get('formedCenterPreview'):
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
                client_qa.delete_world(world, root, run)
                cleanup.update(worldDeleted=True, managedFilesRestored=True, actorRestored=True)
                if (receipt.get('passed') is not True
                        or receipt.get('artifact', {}).get('jarSha256') != candidate['sha256']):
                    raise RuntimeError('Linux GTMB business or artifact assertions failed')
                if job['previewOnly']:
                    verify_preview(receipt, run, job['scenario'], job['meshDiagnostics'])
                elif job['scenario']:
                    verify_paid(receipt, run, job['scenario'], job.get('formedAction'))
                    if job.get('formedAction'):
                        verify_formed_action(receipt, run, job['formedAction'])
                    elif job.get('formedCenterPreview'):
                        verify_formed_center_preview(receipt, run)
                result['status'] = 'PASS'
            finally:
                if (job.get('formedCenterPreview') and config_entries is not None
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
    if args.scenario and not any(row['modId'] == 'gtsr' and row['variant'] == 'normal' for row in artifacts):
        raise ValueError('Include the matching GTSR runtime for the full scenario')
    if args.scenario and not args.preview_only:
        with zipfile.ZipFile(candidate['path']) as archive:
            classes = set(archive.namelist())
            if 'com/miaokatze/gtmb/testlab/costs/mixin/MixinPaidConstructionReply.class' not in classes:
                raise ValueError('Selected Testlab JAR does not include the full paid construction fixture')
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
           'formedCenterPreview': bool(args.formed_center_preview or args.formed_action), 'formedAction': args.formed_action}
    report = {'runId': run, 'status': 'PLANNED', 'transport': 'registered Linux loopback SSH TCP',
              'artifacts': artifacts, 'client': str(root), 'actor': client_qa.ACTOR_UUID, 'heapMiB': 4096,
              'cancelAfterOne': args.cancel_after_one, 'previewOnly': args.preview_only,
              'scenario': args.scenario, 'meshDiagnostics': args.mesh_diagnostics,
              'formedCenterPreview': job['formedCenterPreview'], 'formedAction': args.formed_action}
    if job['formedCenterPreview']:
        profile = host.unredirected(Path(__file__).with_name('profile.py'))
        job['formedCenterProfileSHA256'] = host.sha(profile)
        report['formedCenterProfileSHA256'] = job['formedCenterProfileSHA256']
    if args.scenario:
        report['coldOpenDisplay' if args.preview_only else 'constructionDisplay'] = {'frameLimit': 30, 'width': 1280, 'height': 720, 'fullscreen': False}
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
        if job['formedCenterPreview']:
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
        if job['formedCenterPreview']:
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
            if args.scenario:
                original = b'\n'.join(line for line in original.splitlines() if line.partition(b':')[0] != b'maxFps')
                original += b'\nmaxFps:30\n'
                diagnostics = next(entry for entry in configs if Path(entry['path']).name == 'gtmb-diagnostics.cfg')
                diagnostics.pop('kind', None)
                diagnostics.update(category='diagnostics', properties={'detailedCheckpoints': (
                    'B', 'true' if args.mesh_diagnostics else 'false')})
            stack.enter_context(preparation.prepared(root, configs, run, output / 'client-config', active))
            stack.enter_context(host.installed(root, artifacts, output / 'client-jars', extra_alive=active))
            stack.enter_context(settings(root, {'options.txt': original + b'\nfullscreen:false\npauseOnLostFocus:false\n'
                                                                          b'soundCategory_master:0.0\nrenderDistance:3\n'},
                                         output / 'client-settings', active))
            port = stack.enter_context(remote.forward(ready['port']))
            api, desktop, startup = host.create_private_desktop('MiaoHost-gtmb-dedicated-' + run)
            stack.callback(api.CloseDesktop, desktop)
            report['privateDesktop'] = startup.lpDesktop
            command = client_qa.command_with(launch, {'--username': client_qa.ACTOR, '--uuid': client_qa.ACTOR_UUID,
                                                       '--width': '1280', '--height': '720'})
            command = [value for value in command if not value.startswith('-Xmx')]
            command[1:1] = ['-Xmx4G', *fixture_flags(run, output, job),
                            '-Dmiaotest.host.port=' + str(port)]
            if args.mesh_diagnostics:
                command.insert(1, '-Dgtmb.testlab.coldOpenMeshDiagnostics=true')
            console = stack.enter_context((output / 'client-console.log').open('wb'))
            host.require_memory()
            process = subprocess.Popen(command, cwd=root, stdout=console, stderr=subprocess.STDOUT,
                                       startupinfo=startup, creationflags=subprocess.CREATE_NO_WINDOW)
            stack.callback(stop_client)
            owner['child'] = host.identity(process.pid)
            host.write(lock, owner)
            sent = set()
            until = time.monotonic() + args.timeout
            while active() and time.monotonic() < until:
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
            if args.preview_only:
                sample = verify_preview(server_result, run, args.scenario, args.mesh_diagnostics)
                screenshot = output / 'screenshots/gtmb-cold-open-complete.png'
                if (sample != host.read(output / 'client-0.json') or sample['screenshot'] != screenshot.relative_to(output).as_posix()
                        or not screenshot.is_file()):
                    raise ValueError('Cold preview did not preserve the matching client receipt and complete frame')
            elif args.scenario:
                if verify_paid(server_result, run, args.scenario, args.formed_action) != host.read(output / 'client-0.json'):
                    raise ValueError('Full construction did not preserve its original client receipt')
                if args.formed_action:
                    observed = verify_formed_action(server_result, run, args.formed_action)
                    if observed != host.read(output / 'client-1.json'):
                        raise ValueError('Formed center evidence differs across client and server')
                    if args.formed_action in FORMED_DEMOLITION_ACTIONS:
                        image = 'screenshots/gtmb-center-demolition-confirm.png'
                        if observed['confirmationFrame'] != image or not (output / image).is_file():
                            raise ValueError('The real formed demolition confirmation frame is missing')
                elif args.formed_center_preview:
                    preview = verify_formed_center_preview(server_result, run)
                    images = {'defaultSixScreenshot': 'screenshots/gtmb-center-formed-six-default.png',
                              'screenshot': 'screenshots/gtmb-center-formed-six-to-five.png'}
                    if (preview != host.read(output / 'client-1.json')
                            or any(preview[key] != path or not (output / path).is_file()
                                   for key, path in images.items())):
                        raise ValueError('Formed center client receipt or presented frame is missing')
        report['status'] = 'PASS'
    except (OSError, RuntimeError, ValueError, KeyError) as error:
        report.update(status='FAIL', error=remote.redact(str(error)))
    finally:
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
                if job['formedCenterPreview']:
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
                if fixture.query(['test', '-f', console]).returncode == 0:
                    remote.download(console, output / 'server-console.log')
                elif final.get('status') == 'PASS':
                    raise ValueError('Linux GTMB server console evidence is missing')
                if (final.get('status') != 'PASS' or cleanup.get('clientForced') or not cleanup.get('clientLeaseReleased')
                        or not final.get('cleanup', {}).get('leaseReleased')
                        or not final.get('cleanup', {}).get('worldDeleted')):
                    report.update(status='FAIL', error=report.get('error', 'GTMB Linux fixture restoration failed'))
            except (OSError, RuntimeError, ValueError, KeyError) as error:
                cleanup['linuxServerCleanupError'] = remote.redact(str(error))
                report.update(status='FAIL', error=report.get('error', cleanup['linuxServerCleanupError']))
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
