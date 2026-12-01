"""Connect the GTMB construction fixture to its registered Linux server."""
import argparse
from contextlib import ExitStack
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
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


def fixture_flags(run, output, job):
    flags = ['-Dgtmb.testlab.dedicatedConstruction=true',
            '-Dmiaotest.host.actorUuid=' + client_qa.ACTOR_UUID,
            '-Dmiaotest.host.runId=' + run, '-Dmiaotest.host.receiptDir=' + str(output)]
    if job['cancelAfterOne']:
        flags.append('-Dgtmb.testlab.dedicatedCancellation=true')
    if job.get('scenario'):
        flags.append('-Dgtmb.testlab.dedicatedScenario=' + job['scenario'])
        flags.append('-Dgtmb.testlab.previewOnly=true' if job['previewOnly'] else '-Dgtmb.testlab.paidConstruction=true')
    return flags


def valid_run(value, run):
    return value.get('runId') == run


def server_configs(root, detailed=True):
    for filename, category, setting in (('gtmb-testlab.cfg', 'testlab', 'enabled'),
                                        ('gtmb-diagnostics.cfg', 'diagnostics', 'detailedCheckpoints')):
        path = host.unredirected(root / 'config' / filename)
        yield {'path': str(path), 'module': MODULE, 'category': category,
               'properties': {setting: ('B', 'true' if setting == 'enabled' or detailed else 'false')},
               'originalSHA256': host.sha(path) if path.is_file() else None}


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


def verify_paid(receipt, run, scenario):
    samples = receipt['samples']
    if len(samples) != 1:
        raise ValueError('Expected one full paid construction')
    sample = samples[0]
    client = sample['client']
    cells = FULL_CELLS[scenario] - 1
    if (sample['scenario'] != scenario or sample['sources'] != 'ae-only' or sample['restored'] is not True
            or sample['nativeFormed'] is not True or sample['nativeSectors'] != (6 if scenario == 'center-full' else 0)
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
                or host.sha(work / HELPER) != job['helperSHA256']):
            raise ValueError('Remote run, deadline or helper hash mismatch')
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
            try:
                if stop_requested(work, run):
                    raise RuntimeError('Owned server cancelled before startup')
                world = client_qa.create_world(root, run)
                with ExitStack() as stack:
                    detailed = job['scenario'] is None or job['meshDiagnostics']
                    stack.enter_context(preparation.prepared(root, list(server_configs(root, detailed)), run, output, active))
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
                    host.write(output / 'ready.json', {'runId': run, 'port': port, 'identity': owner['child'],
                                                        'instance': str(root), 'candidateSHA256': candidate['sha256']})
                    until = time.monotonic() + job['timeout']
                    while active() and time.monotonic() < until and not stop_requested(work, run):
                        time.sleep(.4)
                    if not active() or not stop_requested(work, run):
                        raise RuntimeError('Owned Linux GTMB server exited or its client deadline expired')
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
                    verify_paid(receipt, run, job['scenario'])
                result['status'] = 'PASS'
            finally:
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
            if 'com/miaokatze/gtmb/testlab/costs/mixin/MixinPaidConstructionReply.class' not in archive.namelist():
                raise ValueError('Selected Testlab JAR does not include the full paid construction fixture')
    run = str(uuid.uuid4())
    job = {'runId': run, 'timeout': args.timeout, 'helperSHA256': helper_sha256,
           'cancelAfterOne': args.cancel_after_one, 'previewOnly': args.preview_only,
           'scenario': args.scenario, 'meshDiagnostics': args.mesh_diagnostics}
    report = {'runId': run, 'status': 'PLANNED', 'transport': 'registered Linux loopback SSH TCP',
              'artifacts': artifacts, 'client': str(root), 'actor': client_qa.ACTOR_UUID, 'heapMiB': 4096,
              'cancelAfterOne': args.cancel_after_one, 'previewOnly': args.preview_only,
              'scenario': args.scenario, 'meshDiagnostics': args.mesh_diagnostics}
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
                if verify_paid(server_result, run, args.scenario) != host.read(output / 'client-0.json'):
                    raise ValueError('Full construction did not preserve its original client receipt')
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
                remote.download(fixture.server / 'server-console.log', output / 'server-console.log')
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
