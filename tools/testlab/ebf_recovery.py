"""GTMB EBF / center / pre-world owned recovery witnesses and resumption."""
from __future__ import annotations
import argparse
import os
from pathlib import Path
import shutil
import uuid

import client_prepare
import client_qa
import host
import preparation

CENTER_PROFILE = 'center-construction-timing'
CENTER_RECOVERY = 'center-first-frame-recovery'
SETTLED_RECOVERY = 'preview-settled-actor-recovery'
EBF_PREVIEW_PROFILE = 'ebf-demolition-preview'
EBF_PREVIEW_RECOVERY = 'ebf-unformed-preview-recovery'
EBF_DISCONNECT_PROFILE = 'ebf-demolition-disconnect'
EBF_DISCONNECT_RECOVERY = 'ebf-interrupted-demolition-recovery'


def pre_world_recovery_witness(plan, report, result, world, run_id):
    """Recognize an owned client that failed in FML before its scenario registered."""
    receipt_path = host.unredirected(result / 'receipt.json')
    receipt = host.read(receipt_path)
    log_path = host.unredirected(result / 'stdout.log')
    log = log_path.read_text(encoding='utf-8', errors='replace')
    failure = log.find('Caught exception from miaotesthostqa')
    startup = log[failure:failure + 5000] if failure >= 0 else ''
    if (plan.get('clientAdapter', {}).get('ownedIntegrated') is not True
            or report.get('status') != 'FAIL'
            or receipt.get('runId') != run_id or receipt.get('module') != 'gtmb'
            or receipt.get('status') not in ('CANCELLED', 'ERROR')
            or receipt.get('hiddenDesktop', {}).get('handleClosed') is not True
            or receipt.get('cleanup', {}).get('helperRemoved') is not True
            or receipt.get('cleanup', {}).get('worldRetainedForRecovery') != str(world)
            or report.get('nativeReport', {}).get('sha256') != host.sha(receipt_path)
            or 'miaotest.host.HostClientQa.init(' not in startup
            or 'miaotest.host.GtmbEbfActionsController.<init>(' not in startup
            or 'Starting integrated minecraft server' in log
            or (result / 'checks.json').exists() or (result / 'environment.json').exists()):
        raise RuntimeError('Client startup failure before world creation is unproved; preserve world and marker')
    owner_path = host.unredirected(world / '.miaotest-host-owner.json')
    if set(world.iterdir()) != {owner_path}:
        raise RuntimeError('Owned world contains more than the startup owner file; preserve world and marker')
    owner = host.read(owner_path)
    if owner.get('runId') != run_id or owner.get('parent') != str(world.parent):
        raise RuntimeError('Owned startup world identity is unproved; preserve world and marker')
    return {'proof': 'PRE_WORLD_FML_INIT_FAILURE', 'clientReceiptSHA256': host.sha(receipt_path),
            'startupLogSHA256': host.sha(log_path), 'worldOwnerSHA256': host.sha(owner_path)}


def center_recovery_witness(plan, report, result, evidence, world, run_id):
    """Bind native resumption to the canceled center scenario and its original saved checkpoints."""
    receipt_path = host.unredirected(result / 'receipt.json')
    checkpoint = host.unredirected(result / 'four-machine-actor-recovery.snbt')
    archived_checkpoint = host.unredirected(evidence / 'client' / checkpoint.name)
    checkpoint_hash = host.sha(checkpoint)
    original = host.read(receipt_path)
    cleanup = original.get('cleanup', {})
    with (result / 'stdout.log').open(encoding='utf-8', errors='replace') as stream:
        flags = stream.readline().removeprefix('Picked up JAVA_TOOL_OPTIONS: ').split()
    flags += original.get('command', [])
    ab_flags = [flag for flag in flags if flag.startswith('-Dgtmb.testlab.firstFrameAB=')]
    profile = plan.get('case')
    preview = profile == 'preview-performance'
    if (profile not in (CENTER_PROFILE, 'preview-performance') or plan.get('clientAdapter', {}).get('mode') != profile
            or report.get('case') != profile or report.get('status') != 'FAIL'
            or report.get('nativeReport', {}).get('sha256') != host.sha(receipt_path)
            or original.get('runId') != run_id or original.get('module') != 'gtmb'
            or original.get('status') != 'CANCELLED' or original.get('cancellationRequested') is not True
            or original.get('forcedStop') is not False or original.get('hiddenDesktop', {}).get('handleClosed') is not True
            or cleanup.get('helperRemoved') is not True or cleanup.get('nativeBusinessRestored') is not False
            or cleanup.get('worldRetainedForRecovery') != str(world)
            or checkpoint_hash != host.sha(archived_checkpoint)):
        raise RuntimeError('Canceled GTMB center run or its exact actor checkpoint is unproved; preserve world and marker')
    witness = {'proof': 'GTMB_FIRST_FRAME_CHECKPOINT', 'checkpoint': str(checkpoint), 'checkpointSHA256': checkpoint_hash}
    if preview:
        if any(flag not in flags for flag in ('-Dgtmb.testlab.centerCandidateTiming=true', '-Dgtmb.testlab.dedupTiming=true')):
            raise RuntimeError('Original run did not opt in to combined GTMB center timing')
        if (result / 'preview-measurements.json').exists() or (result / 'gtmb-four-machine-runtime.json').exists():
            raise RuntimeError('Center preview or business was reached; preserve original recovery state')
        center = host.unredirected(result / 'center-neighbor-owned-recovery.txt')
        archived_center = host.unredirected(evidence / 'client' / center.name)
        center_hash = host.sha(center)
        if center_hash != host.sha(archived_center):
            raise RuntimeError('Original center footprint checkpoint differs from archived bytes')
        witness.update(proof='GTMB_OWNED_CENTER_PREVIEW_CHECKPOINT', centerCheckpoint=str(center),
                       centerCheckpointSHA256=center_hash)
    elif not ab_flags or ab_flags[-1] != '-Dgtmb.testlab.firstFrameAB=true':
        raise RuntimeError('Original run did not opt in to first-frame comparison')
    return witness


def settled_preview_witness(plan, report, result, evidence, world, run_id):
    """Only the already settled 34-cell inventory teardown, never a live construction or unknown player death."""
    import importlib.util
    import sys
    import re
    def verify(condition):
        if not condition:
            raise RuntimeError('Settled preview ownership, stock or receipt is unproved; preserve the world')
    def archived(name):
        local = host.unredirected(result / name)
        verify(host.sha(local) == host.sha(host.unredirected(evidence / 'client' / name)))
        return local
    original_path = archived('receipt.json')
    original = host.read(original_path)
    runtime_path = archived('gtmb-four-machine-runtime.json')
    runtime = host.read(runtime_path)
    checks = host.read(archived('checks.json'))
    checkpoint = archived('four-machine-actor-recovery.snbt')
    verify(plan['case'] == plan['clientAdapter']['mode'] == report['case'] == 'preview-performance'
           and report['status'] == 'FAIL' and report['nativeReport']['sha256'] == host.sha(original_path)
           and original['runId'] == runtime['runId'] == checks['runId'] == run_id
           and original['status'] == 'CANCELLED' and original['cancellationRequested'] is True
           and original['forcedStop'] is False and original['hiddenDesktop']['handleClosed'] is True
           and original['cleanup']['helperRemoved'] is True and original['cleanup']['nativeBusinessRestored'] is False
           and original['cleanup']['worldRetainedForRecovery'] == runtime['retainedOwnedWorld'] == str(world)
           and runtime['passed'] is False and runtime['phase'] == 29 and runtime['cleanupPending'] is True
           and runtime['ebfActionsSlicePassed'] is True and runtime['retainedBlueprintOutcome'] == 'NOT_RUN'
           and runtime['restorationFailure'] == 'java.lang.IllegalStateException: Fixture no longer owns the installed inventory layout'
           and all(checks[a['modId'] + 'Artifact']['jarSha256'] == a['sha256'] for a in plan['artifacts']))
    steps = runtime['steps'][-3:]
    verify([v['name'] for v in steps] == ['native-terminal', 'native-terminal-write-accounting',
            'formed-demolished-to-inventory'] and all(v['machine'] == 'ebf' and not v['aeCycle'] for v in steps)
           and 'phase=COMPLETE,placed=34,' in steps[0]['evidence']
           and steps[1]['evidence'].startswith('placed=34; expected=34;'))
    settings = 'client-settings/settings-recovery/'
    metadata = host.read(archived(settings + 'inventory.json'))
    root = world.parent.parent
    verify(metadata['root'] == str(root) and metadata['owner']['runId'] == run_id
           and metadata['files'] == {'options.txt': True}
           and host.read(archived(settings + 'restoration.json'))['restored'] is True
           and host.sha(archived(settings + 'options.txt')) == host.sha(host.unredirected(root / 'options.txt')))
    # Decode only the registered run-owned actor and its OpenBlocks inventory receipts, without loading a game.
    src = Path(__file__).resolve().parents[1] / 'hologram/followup/v0111/analyze_raw_cut_nbt.py'
    spec = importlib.util.spec_from_file_location('settled_nbt', src)
    n = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = n
    spec.loader.exec_module(n)
    def saved(kind):
        path, = (world / 'data').glob('inventory-MiaoHostQA-*-' + kind + '-0.dat')
        row = n.read_nbt(host.unredirected(path)).value
        verify(row['Type'].value == kind and row['PlayerUUID'].value == client_qa.ACTOR_UUID
               and row['PlayerName'].value == 'MiaoHostQA')
        return row, path
    death, death_path = saved('death')
    tomb, tomb_path = saved('grave')
    verify(tomb['Placed'].value == 1 and tomb['Created'].value >= death['Created'].value)
    x, y, z = [tomb['GraveLocation'].value[key].value for key in 'XYZ']
    actor = n.read_nbt(host.unredirected(world / 'playerdata' / (client_qa.ACTOR_UUID + '.dat'))).value
    player = n.read_nbt(host.unredirected(world / 'level.dat')).value['Data'].value['Player'].value
    verify(all(not a['Inventory'].value and a['DeathTime'].value > 0 and a['Dimension'].value == 0
               and a['playerGameType'].value == 0 for a in [player, actor]))
    snap = checkpoint.read_text(encoding='utf-8')
    anchor = re.search(r'anchor:\[(-?\d+),80,(-?\d+),\]', snap)
    verify(anchor and abs(x - int(anchor[1])) <= 5 and abs(z - int(anchor[2])) <= 5 and 0 < y < 12)
    verify('actor:"' + client_qa.ACTOR_UUID + '"' in snap and 'ownedSave:"' + str(world) + '"' in snap)
    region = host.unredirected(world / 'region' / f'r.{x >> 9}.{z >> 9}.mca')
    tile, = n.RegionWorld(world, 0, {}).chunk(x >> 4, z >> 4)[1][(x, y, z)]
    items = tile.value['Items'].value
    verify(tile.value['id'].value == 'openblocks_grave' and tile.value['perishedUsername'].value == 'MiaoHostQA'
           and items == tomb['Inventory'].value['Items'].value and len(items) == 21
           and items[:20] == death['Inventory'].value['Items'].value)
    expected = [('OpenComputers:item', 98, 1), ('questbook:ItemQuestBook', 0, 1),
                ('gtmb:neko_hologram_projector', 0, 1), ('gregtech:gt.blockmachines', 1000, 2),
                ('amazingtrophies:trophy', 0, 1)]
    expected += [('gregtech:gt.blockmachines', m, c) for c, ms in
                 [(9, (41, 51, 61, 71, 81, 91)), (8, (42, 52, 62, 72, 82, 92)), (9, (90,))] for m in ms]
    expected += [('gregtech:gt.blockcasings', 11, 10), ('gregtech:gt.blockcasings5', 0, 16), ('minecraft:skull', 3, 1)]
    for i, item in enumerate(items):
        r = item.value
        verify(r['Slot'].value == i and (r['id'].value, r['Damage'].value, r['Count'].value) == expected[i]
               and ('tag' in r) == (i in (2, 4, 20)))
    trophy = items[4].value['tag'].value
    verify(trophy['uuid'].value == client_qa.ACTOR_UUID and trophy['trophyID'].value == 'electric_blast_furnace'
           and trophy['name'].value == 'MiaoHostQA')
    proof = dict(runId=run_id, actor=client_qa.ACTOR_UUID, world=str(world), grave=[x, y, z],
                 tomb=tomb_path.name, tombSHA256=host.sha(tomb_path), deathSHA256=host.sha(death_path),
                 regionSHA256=host.sha(region), runtimeSHA256=host.sha(runtime_path), items=expected,
                 checkpointSHA256=host.sha(checkpoint), originalSlots=2)
    return dict(proof='GTMB_SETTLED_PREVIEW_ACTOR', checkpoint=str(checkpoint),
                checkpointSHA256=host.sha(checkpoint), settledActor=proof)


def native_recovery_bundle(bundle, plan):
    if bundle is None:
        raise ValueError('Native recovery requires an explicit frozen full Testlab bundle')
    artifacts = host.bundle_artifacts(bundle, 'gtmb')
    prior = {entry['modId']: entry for entry in plan['artifacts']}
    selected = {entry['modId']: entry for entry in artifacts}
    if (set(selected) != set(prior) or 'gtsr' not in selected or selected['gtsr']['variant'] != 'normal'
            or any(selected[modid]['sha256'] != prior[modid]['sha256'] for modid in selected if modid != 'gtmb')
            or any(selected['gtmb'].get(key) != prior['gtmb'].get(key) for key in ('version', 'sourceCommit'))):
        raise RuntimeError('Native recovery requires the same production source, Core and GTSR runtime as the original run')
    return artifacts


def ebf_preview_recovery_witness(plan, report, result, evidence, world, run_id):
    """Prove the original EBF preview crash and locate its exact original actor checkpoint."""
    receipt_path = host.unredirected(result / 'receipt.json')
    checks_path = host.unredirected(result / 'checks.json')
    log_path = host.unredirected(result / 'stdout.log')
    checkpoint = host.unredirected(result / 'four-machine-actor-recovery.snbt')
    archived = host.unredirected(evidence / 'client' / checkpoint.name)
    checkpoint_hash = host.sha(checkpoint)
    original, checks = host.read(receipt_path), host.read(checks_path)
    cleanup = original.get('cleanup', {})
    log = log_path.read_text(encoding='utf-8', errors='replace')
    crash = ('java.lang.IllegalAccessError: failed to access class '
             'com.miaokatze.gtmb.client.hologram.HologramEbfDemolitionPreviewProbe from class '
             'cpw.mods.fml.common.eventhandler.ASMEventHandler_')
    if (plan.get('case') != EBF_PREVIEW_PROFILE or plan.get('clientAdapter', {}).get('mode') != EBF_PREVIEW_PROFILE
            or report.get('case') != EBF_PREVIEW_PROFILE or report.get('status') != 'FAIL'
            or report.get('nativeReport', {}).get('sha256') != host.sha(receipt_path)
            or original.get('runId') != run_id or original.get('module') != 'gtmb'
            or original.get('status') != 'CANCELLED' or original.get('cancellationRequested') is not True
            or original.get('hiddenDesktop', {}).get('handleClosed') is not True
            or cleanup.get('helperRemoved') is not True or cleanup.get('nativeBusinessRestored') is not False
            or cleanup.get('worldRetainedForRecovery') != str(world)
            or checks.get('runId') != run_id or checks.get('profile') != EBF_PREVIEW_PROFILE
            or checks.get('status') != 'FAIL' or 'nativeProfile' in checks
            or not any(check.get('name') == 'ebf.survival-actor' and check.get('pass') is True
                       for check in checks.get('checks', []))
            or crash not in log or 'HologramEbfDemolitionPreviewProbe_worldPost_RenderWorldLastEvent' not in log
            or checkpoint_hash != host.sha(archived)):
        raise RuntimeError('Original GTMB unformed preview crash or its exact checkpoint is unproved')
    return {'proof': 'GTMB_EBF_UNFORMED_PREVIEW_CRASH', 'checkpoint': str(checkpoint),
            'checkpointSHA256': checkpoint_hash, 'sourceChecksSHA256': host.sha(checks_path),
            'sourceLogSHA256': host.sha(log_path)}


def ebf_disconnect_recovery_witness(plan, report, result, evidence, world, run_id):
    """Bind the restored fixture to the original stopped run and its stable native relogin observation."""
    profile = EBF_DISCONNECT_PROFILE
    receipt_path = host.unredirected(result / 'receipt.json')
    checkpoint = host.unredirected(result / 'four-machine-actor-recovery.snbt')
    runtime_path = host.unredirected(result / 'gtmb-four-machine-runtime.json')
    receipt, native = host.read(receipt_path), host.read(runtime_path)
    checks = host.read(host.unredirected(result / 'checks.json'))
    proof = native.get('ebfDemolitionDisconnect', {})
    cleanup = receipt.get('cleanup', {})
    checkpoint_sha, runtime_sha = host.sha(checkpoint), host.sha(runtime_path)
    expected_artifacts = plan.get('artifacts', [])
    if (plan.get('case') != profile or plan.get('clientAdapter', {}).get('mode') != profile
            or report.get('case') != profile or report.get('status') != 'FAIL'
            or receipt.get('runId') != run_id or receipt.get('module') != 'gtmb'
            or report.get('nativeReport', {}).get('sha256') != host.sha(receipt_path)
            or receipt.get('status') != 'CANCELLED' or receipt.get('cancellationRequested') is not True
            or receipt.get('forcedStop') is not False or receipt.get('hiddenDesktop', {}).get('handleClosed') is not True
            or cleanup.get('helperRemoved') is not True or cleanup.get('nativeBusinessRestored') is not False
            or cleanup.get('worldRetainedForRecovery') != str(world)
            or checks.get('runId') != run_id or checks.get('profile') != profile or checks.get('status') != 'FAIL'
            or checks.get('failure') != 'java.lang.AssertionError: Owned host requested stop'
            or not client_qa.integrated_shutdown_complete(checks)
            or (checks.get('integratedLifecycle') or {}).get('noServerCreated') is not False
            or not any(check.get('name') == 'ebf.disconnect-original-server-stopped' and check.get('pass') is True
                       for check in checks.get('checks', []))
            or native.get('runId') != run_id or native.get('slice') != profile or native.get('passed') is not False
            or native.get('cleanupPending') is not True or native.get('ebfDemolitionDisconnectPassed') is not True
            or proof.get('scenario') != 'DISCONNECT' or proof.get('step') != 'VERIFY_STABLE'
            or proof.get('removedBeforeDisconnect') != 7 or not isinstance(proof.get('postLoginSample'), str)
            or not all(proof.get(key) is True for key in ('serverObservedLogout', 'newConnectionSameActor',
                       'recoveryClearAfterReconnect', 'noAdditionalWritesOrDelivery'))
            or not expected_artifacts or any(checks.get(entry['modId'] + 'Artifact', {}).get('jarSha256')
                                            != entry['sha256'] for entry in expected_artifacts)
            or checkpoint_sha != host.sha(host.unredirected(evidence / 'client' / checkpoint.name))
            or runtime_sha != host.sha(host.unredirected(evidence / 'client' / runtime_path.name))):
        raise RuntimeError('Original GTMB disconnect restoration checkpoint is unproved')
    return {'proof': 'GTMB_EBF_DISCONNECT_BEFORE_CLEANUP', 'checkpoint': str(checkpoint),
            'checkpointSHA256': checkpoint_sha, 'disconnectWitness': str(runtime_path),
            'disconnectWitnessSHA256': runtime_sha}


def reopen_gtmb_recovery(registry, bundle, root, world, attempt, run_id, witness, artifacts, timeout, marker, java_alive, profile):
    result = attempt / 'client'
    resume = {'world': world, 'result': result, 'stopId': attempt.name,
              'checkpoint': attempt / run_id / Path(witness['checkpoint']).name,
              'checkpointSHA256': witness['checkpointSHA256'], 'ebfPreview': profile == EBF_PREVIEW_PROFILE}
    proof_key = {EBF_PREVIEW_PROFILE: 'ebfDemolitionPreviewRecoveryPassed',
                 EBF_DISCONNECT_PROFILE: 'ebfDemolitionDisconnectRecoveryPassed',
                 CENTER_PROFILE: 'centerFirstFrameRecoveryPassed'}[profile]
    if 'settledActor' in witness:
        proof_key = 'settledPreviewRecoveryPassed'
        resume['centerCheckpoint'] = attempt / run_id / 'settled-preview-actor.json'
    if 'centerCheckpoint' in witness:
        resume.update(centerCheckpoint=attempt / run_id / Path(witness['centerCheckpoint']).name,
                      centerCheckpointSHA256=witness['centerCheckpointSHA256'])
    if 'disconnectWitness' in witness:
        resume.update(disconnectWitness=attempt / run_id / Path(witness['disconnectWitness']).name,
                      disconnectWitnessSHA256=witness['disconnectWitnessSHA256'])
    options = host.unredirected(root / 'options.txt')
    options_hash = host.sha(options) if options.is_file() else None
    changes = preparation.changes(root, 'gtmb', client=True)
    attempt.mkdir(parents=True, exist_ok=False)
    receipt = {'runId': run_id, 'attemptId': attempt.name, 'status': 'ERROR', 'artifacts': artifacts,
               'instance': str(root), 'world': str(world), 'clientEvidence': str(result),
               'checkpointSHA256': resume['checkpointSHA256'], 'startedAt': host.stamp()}
    try:
        host.require_memory()
        client_prepare.validate_launch(host.read(client_qa.workspace('gtmb') / 'client-launch.json'), dependencies=False)
        resume['checkpoint'].parent.mkdir()
        shutil.copy2(witness['checkpoint'], resume['checkpoint'])
        if host.sha(resume['checkpoint']) != resume['checkpointSHA256']:
            raise RuntimeError('Actor recovery checkpoint changed after verification')
        if 'settledActor' in witness:
            host.write(resume['centerCheckpoint'], witness['settledActor'])
            resume['centerCheckpointSHA256'] = host.sha(resume['centerCheckpoint'])
        elif 'centerCheckpoint' in resume:
            shutil.copy2(witness['centerCheckpoint'], resume['centerCheckpoint'])
            if host.sha(resume['centerCheckpoint']) != resume['centerCheckpointSHA256']:
                raise RuntimeError('Center footprint checkpoint changed after verification')
        if 'disconnectWitness' in resume:
            shutil.copy2(witness['disconnectWitness'], resume['disconnectWitness'])
            if host.sha(resume['disconnectWitness']) != resume['disconnectWitnessSHA256']:
                raise RuntimeError('Native disconnect witness changed after verification')
        lock = root / '.testlab-host/lease.json'
        owner = host.read(lock)
        owner['stopRequestId'] = attempt.name
        host.write(lock, owner)
        marker_path = str(root / '.testlab-host/business-recovery-pending.json')
        with preparation.prepared(root, changes, run_id, attempt, java_alive, ignore_recovery=(marker_path,)):
            with host.installed(root, artifacts, attempt, extra_alive=java_alive):
                args = argparse.Namespace(run=run_id, owner_host_run=run_id, module='gtmb', registry=registry,
                                          mode=profile, heap_gib=host.HEAP_GIB, workspace=client_qa.workspace('gtmb'),
                                          client_sandbox=root, bundle=bundle, deadline=timeout)
                outcome = client_qa.run(args, recovery=resume)
        client = host.read(result / 'receipt.json')
        checks = host.read(result / 'checks.json')
        native = checks.get('nativeProfile', {})
        environment = host.read(result / 'environment.json')
        configs = host.read(attempt / 'prepare-configs/inventory.json')
        config_bytes_restored = all((host.sha(entry['path']) if Path(entry['path']).is_file() else None)
                                    == entry['originalSHA256'] for entry in configs['files'])
        receipt['cleanup'] = {'jarsRestored': host.read(attempt / 'jar-recovery.json').get('state') == 'RESTORED',
                              'configRestored': configs.get('state') == 'RESTORED' and config_bytes_restored,
                              'optionsRestored': (host.sha(options) if options.is_file() else None) == options_hash}
        if (outcome != 0 or client.get('status') != 'PASS' or client.get('runId') != run_id
                or client.get('hiddenDesktop', {}).get('handleClosed') is not True or client.get('forcedStop') is not False
                or client.get('cleanup', {}).get('helperRemoved') is not True or java_alive()
                or checks.get('runId') != run_id or checks.get('status') != 'PASS'
                or checks.get('profile') != profile or not client_qa.integrated_shutdown_complete(checks)
                or (checks.get('integratedLifecycle') or {}).get('noServerCreated') is not False
                or not client_qa.native_business_restored(checks, run_id) or native.get(proof_key) is not True
                or native.get('checkpointSha256') != resume['checkpointSHA256'] or native.get('actor') != client_qa.ACTOR_UUID
                or 'centerCheckpoint' in resume and native.get('centerCheckpointSha256') != resume['centerCheckpointSHA256']
                or 'disconnectWitness' in resume and native.get('disconnectWitnessSha256') != resume['disconnectWitnessSHA256']
                or native.get('fixtureRestored') is not True or native.get('actorRestored') is not True
                or native.get('ownedSave') != str(world) or environment.get('runId') != run_id
                or environment.get('ownedSave') != str(world) or environment.get('policyOwnsWorld') is not True
                or environment.get('serverStopped') is not True or environment.get('registered') is not False
                or any(checks.get(entry['modId'] + 'Artifact', {}).get('jarSha256') != entry['sha256'] for entry in artifacts)
                or not all(receipt['cleanup'].values())):
            raise RuntimeError('Native GTMB actor/fixture recovery, shutdown or instance restoration is unproved')
        receipt.update(status='PASS', checksSHA256=host.sha(result / 'checks.json'),
                       environmentSHA256=host.sha(result / 'environment.json'), nativeProfile=native)
    except BaseException as error:
        receipt['error'] = str(error)
        raise
    finally:
        receipt['finishedAt'] = host.stamp()
        host.write(attempt / 'report.json', receipt)
    return {'nativeRecovery': str(attempt / 'report.json'), 'nativeRecoverySHA256': host.sha(attempt / 'report.json')}


def verified_ebf_cleanup_receipt(saved, original, evidence):
    """Bind a finished native recovery to this run before retrying file cleanup."""
    if (saved.get('status') not in ('NATIVE_RESTORED', 'RECOVERED')
            or any(saved.get(key) != value for key, value in original.items() if key != 'status')):
        raise RuntimeError('Recovery receipt differs from the original run or bundle')
    report_path = host.unredirected(Path(saved['nativeRecovery']))
    if (report_path.parent.parent != evidence / 'native-recovery' or report_path.name != 'report.json'
            or host.sha(report_path) != saved.get('nativeRecoverySHA256')):
        raise RuntimeError('Native recovery report path or hash mismatch')
    native = host.read(report_path)
    if (native.get('status') != 'PASS' or native.get('attemptId') != report_path.parent.name
            or native.get('runId') != original['runId'] or native.get('world') != original['world']
            or native.get('checkpointSHA256') != original['checkpointSHA256']
            or native.get('artifacts') != original['artifacts']):
        raise RuntimeError('Native recovery receipt does not match this fixture')
    return saved


def recover_gtmb_world(registry, evidence_root, run_id, execute, case=None, bundle=None, timeout=900):
    """Finish exact owned cleanup with native restoration or verified pre-world failure evidence."""
    if not run_id or str(uuid.UUID(run_id)) != run_id:
        raise ValueError('Client recovery requires the exact original run UUID')
    native_cases = {CENTER_RECOVERY: (CENTER_PROFILE, center_recovery_witness),
                    SETTLED_RECOVERY: (CENTER_PROFILE, settled_preview_witness),
                    EBF_PREVIEW_RECOVERY: (EBF_PREVIEW_PROFILE, ebf_preview_recovery_witness),
                    EBF_DISCONNECT_RECOVERY: (EBF_DISCONNECT_PROFILE, ebf_disconnect_recovery_witness)}
    reopen = case in native_cases
    if not reopen and (case not in (None, 'all') or bundle is not None):
        raise ValueError('Native recovery needs an explicit supported recovery case')
    ebf_preview = case == EBF_PREVIEW_RECOVERY
    item = host.registered(registry, 'gtmb', 'client')
    root = item['_path']
    marker = host.unredirected(root / '.testlab-host/business-recovery-pending.json')
    evidence = host.unredirected(evidence_root / run_id)
    world = host.unredirected(root / 'saves' / ('MiaoHost-' + run_id))
    result = host.unredirected(client_qa.workspace('gtmb') / 'client-runs' / run_id)
    plan = host.read(evidence / 'plan.json')
    report_path = evidence / 'report.json'
    report = host.read(report_path)
    checks_path = result / 'checks.json'
    environment_path = result / 'environment.json'
    pid = host.read(result / 'pid.json')
    if (plan.get('runId') != run_id or plan.get('module') != 'gtmb' or plan.get('lane') != 'client'
            or plan.get('instance') != str(root)
            or plan.get('clientAdapter', {}).get('businessRecoveryRequired') is not True
            or report.get('runId') != run_id or report.get('module') != 'gtmb'
            or host.read(result / 'owner.json') != {'runId': run_id, 'module': 'gtmb'}
            or pid.get('hostRunId') != run_id or not pid.get('identity')):
        raise RuntimeError('Original GTMB run ownership could not be verified')
    pre_world = not checks_path.exists() and not environment_path.exists()
    if reopen and pre_world:
        raise RuntimeError('Native resumption requires a previously running owned world')
    if not pre_world:
        checks = host.read(checks_path)
        environment = host.read(environment_path)
        if (checks.get('runId') != run_id or environment.get('runId') != run_id
                or environment.get('ownedSave') != str(world) or environment.get('policyOwnsWorld') is not True
                or environment.get('serverStopped') is not True or environment.get('registered') is not False
                or (not ebf_preview and not client_qa.integrated_shutdown_complete(checks))
                or (not reopen and not client_qa.native_business_restored(checks, run_id))):
            raise RuntimeError('Native business restoration or clean shutdown is unproved; preserve world and marker')
        if reopen and not ebf_preview and (checks.get('profile') != plan.get('case') or checks.get('status') != 'FAIL'
                       or checks.get('failure') != 'java.lang.AssertionError: Owned host requested stop'
                       or (checks.get('integratedLifecycle') or {}).get('noServerCreated') is not False):
            raise RuntimeError('Original first-frame client did not stop with the expected owned cancellation')
    cleanup = report.get('cleanup', {})
    # A cancelled integrated run records the exact options snapshot separately (verified in settled_preview_witness).
    required = ('jarsRestored', 'configRestored') if case == SETTLED_RECOVERY else ('jarsRestored', 'configRestored', 'optionsRestored')
    if not all(cleanup.get(key) is True for key in required):
        raise RuntimeError('Original instance files are not proven restored')
    archived = host.unredirected(marker.with_name(f'business-recovery-resolved-{run_id}.json'))
    receipt_path = evidence / 'client-recovery.json'
    marker_state = {'runId': run_id, 'world': str(world), 'evidence': str(result)}

    def verify_pending():
        if host.recovery_pending(item) != [str(marker)]:
            raise RuntimeError('Client has a different or additional pending recovery')
        if host.read(marker) != marker_state or archived.exists():
            raise RuntimeError('Recovery marker no longer matches the exact owned test run')
        if host.alive(pid['identity']) or (root / 'mods/miaotest-host-client-qa.jar').exists():
            raise RuntimeError('Owned client or helper is still present')

    verify_pending()
    receipt = {'status': 'PLANNED', 'runId': run_id, 'originalStatus': report.get('status'),
               'world': str(world), 'hostReportSHA256': host.sha(report_path)}
    witness = pre_world_recovery_witness(plan, report, result, world, run_id) if pre_world else None
    if witness is not None:
        receipt.update(witness)
    else:
        receipt.update(originalChecksStatus=checks.get('status'), checksSHA256=host.sha(checks_path))
    if reopen:
        if item.get('pack') != 'GTNH 2.9.2':
            raise RuntimeError('Native recovery requires the registered GTNH 2.9.2 client')
        profile, identify_witness = native_cases[case]
        native_witness = identify_witness(plan, report, result, evidence, world, run_id)
        artifacts = native_recovery_bundle(bundle, plan)
        if case == SETTLED_RECOVERY and {a['modId']: a['sha256'] for a in artifacts} != {
                a['modId']: a['sha256'] for a in plan['artifacts']}:
            raise RuntimeError('Settled preview recovery requires every original runtime binary')
        receipt.update(native_witness, artifacts=artifacts)
        attempt = host.unredirected(evidence / 'native-recovery' / str(uuid.uuid4()))
        attempt_pid = attempt / 'client/pid.json'

        def java_alive():
            return attempt_pid.is_file() and host.alive(host.read(attempt_pid).get('identity'))

    if not execute:
        return receipt
    ebf_case = case in (EBF_PREVIEW_RECOVERY, EBF_DISCONNECT_RECOVERY)
    with host.lease(root, run_id, attempt if reopen else evidence, java_alive if reopen else None):
        verify_pending()
        if witness is not None and pre_world_recovery_witness(plan, report, result, world, run_id) != witness:
            raise RuntimeError('Client startup evidence changed during recovery; preserve world and marker')
        if reopen:
            if identify_witness(plan, report, result, evidence, world, run_id) != native_witness:
                raise RuntimeError('Original native recovery checkpoint changed during recovery')
            if ebf_case and receipt_path.is_file():
                receipt = verified_ebf_cleanup_receipt(host.read(receipt_path), receipt, evidence)
            else:
                owner = host.read(host.unredirected(world / '.miaotest-host-owner.json'))
                if (owner.get('runId') != run_id or owner.get('parent') != str(world.parent)
                        or not host.unredirected(world / 'level.dat').is_file()):
                    raise RuntimeError('Saved integrated world ownership or level is unproved')
                receipt.update(reopen_gtmb_recovery(registry, bundle, root, world, attempt, run_id, native_witness,
                                                   artifacts, timeout, marker_state, java_alive, profile))
                verify_pending()
                if ebf_case:
                    receipt['status'] = 'NATIVE_RESTORED'
                    host.write(receipt_path, receipt)
        if world.exists():
            client_qa.delete_world(world, world.parent, run_id)
        elif not ebf_case and (not receipt_path.is_file() or host.read(receipt_path).get('worldRemoved') is not True):
            raise RuntimeError('Owned world is missing without a host cleanup receipt')
        if world.exists():
            raise RuntimeError('Owned world cleanup incomplete; preserve recovery marker')
        receipt.update(status='RECOVERED', worldRemoved=True, markerArchive=str(archived), finishedAt=host.stamp())
        host.write(receipt_path, receipt)
        os.replace(marker, archived)
    return receipt
