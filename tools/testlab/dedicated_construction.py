"""Run GTMB's explicitly enabled dedicated construction Testlab fixture on the registered pair."""
import argparse
import contextlib
import json
from pathlib import Path
import shutil
import subprocess
import sys
import time
import uuid

sys.path.insert(0, str(Path(__file__).resolve().parents[3] / "tools/testlab"))
import client_qa
import client_prepare
import host
import preparation
from file_state import settings


def arguments():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bundle", required=True, type=Path)
    parser.add_argument("--evidence", required=True, type=Path)
    parser.add_argument("--timeout", type=int, default=300)
    parser.add_argument("--remote-linux", action="store_true")
    parser.add_argument("--execute", action="store_true")
    parser.add_argument("--cancel-after-one", action="store_true", help="Append a Linux joint-source cancellation arm")
    parser.add_argument("--preview-only", action="store_true", help="Open a complete target on an unformed controller")
    parser.add_argument("--scenario", choices=("forge-full", "center-full", "carried-controller-ebf",
                                               "carried-controller-center", "carried-controller-quick", "assembly-area",
                                               "assembly-dev10"))
    parser.add_argument("--assembly", choices=("on", "off", "baseline"),
                        help="Observe construction effects or measure the tagged pre-effects baseline")
    parser.add_argument("--movie", type=Path, metavar="FFMPEG", help="Record the dev10 game frames and isolated mixer")
    parser.add_argument("--movie-audio-reference", type=Path, help="Approved score manifest for synchronizing EX and thunder")
    parser.add_argument("--movie-reference", type=Path, help="Directory containing the three approved dev10 films and JSON")
    parser.add_argument("--formed-action",
                        choices=("cold-baseline", "cold", "cold-one", "cold-unformed",
                                 "creative-baseline", "creative-demolish", "survival-demolish",
                                 "shape-center-roundtrip", "shape-center-main", "shape-tower"),
                        help="Run a native action after the owned paid center fixture")
    parser.add_argument("--mesh-diagnostics", action="store_true", help="Collect client mesh counters during the preview")
    parser.add_argument("--motion-trace", choices=("timing", "capture", "overhead"),
                        help="Collect paid motion or dev10 handoff witnesses; capture saves PNGs; overhead adds a diagnostic upward view")
    parser.add_argument("--light-study", action="store_true",
                        help="Separate server lighting diagnostics in an owned full or area fixture only")
    args = parser.parse_args()
    if args.light_study and (not args.remote_linux or args.preview_only or args.formed_action
                             or args.scenario not in ("assembly-area", "forge-full", "center-full")
                             or args.assembly not in ("on", "off")):
        parser.error("Lighting diagnostics require a registered, dedicated paid or area fixture")
    if args.motion_trace == "overhead" and (args.assembly != "on" or args.scenario not in ("forge-full", "center-full")):
        parser.error("An overhead view is a separate paid forge or center picture run with assembly on")
    if args.motion_trace and (not args.remote_linux or args.scenario not in (
            "forge-full", "center-full", "carried-controller-ebf", "assembly-dev10")
                              or args.preview_only or args.assembly not in ("on", "off") or args.formed_action):
        parser.error("Motion sampling requires a registered paid build or dev10 with explicit assembly on/off")
    if (args.scenario in ("carried-controller-ebf", "carried-controller-center", "carried-controller-quick",
                          "assembly-area", "assembly-dev10") and args.preview_only):
        parser.error("The selected scenario supplies its own client and server fixture")
    if args.scenario in ("carried-controller-center", "carried-controller-quick") and args.assembly:
        parser.error("Use the dedicated carried and animation scenarios for independent timing")
    if args.assembly and (not args.scenario or not args.remote_linux or args.preview_only):
        parser.error("--assembly requires a Linux world-edit scenario")
    if args.assembly == "baseline" and (args.scenario != "center-full" or args.formed_action):
        parser.error("The pre-effects baseline is the paid center-full scenario")
    if args.movie and (args.scenario != "assembly-dev10" or args.assembly != "on" or not args.movie_reference):
        parser.error("--movie requires --scenario assembly-dev10 --assembly on and --movie-reference")
    if args.scenario in ("assembly-area", "assembly-dev10") and args.assembly not in ("on", "off"):
        parser.error("The area effects scenario requires --assembly on or off")
    if args.formed_action and (args.scenario != "center-full" or not args.remote_linux or args.preview_only):
        parser.error("Formed actions require --remote-linux --scenario center-full paid construction")
    if args.preview_only and not args.scenario:
        parser.error("--preview-only requires a full --scenario")
    if args.scenario and (not args.remote_linux or args.cancel_after_one):
        parser.error("Full preview and paid construction scenarios require --remote-linux without cancellation")
    if args.mesh_diagnostics and not args.preview_only:
        parser.error("--mesh-diagnostics requires --preview-only")
    if args.cancel_after_one and not args.remote_linux:
        parser.error("--cancel-after-one requires --remote-linux")
    return args


def verification(args):
    server = host.registered(host.REGISTRY, "gtmb", "server")
    client = host.registered(host.REGISTRY, "gtmb", "client")
    host.server_world(server)
    for item in (server, client):
        if host.recovery_pending(item) or (item["_path"] / ".testlab-host/lease.json").exists():
            raise RuntimeError(f"Existing recovery or lease for {item['_path']}")
    host.require_java26(server["server_java"])
    host.require_java26(client["client_java"])
    host.require_memory(2)
    metadata = client_qa.workspace("gtmb")
    launch = host.read(metadata / "client-launch.json")
    client_prepare.validate_launch(launch, dependencies=False)
    helper = metadata / "miaotest-host-client-qa.jar"
    if host.sha(helper) != host.read(metadata / "host-helper-compile.json")["jarSHA256"]:
        raise RuntimeError("Existing host environment helper does not match its compile receipt")
    if Path(launch["cwd"]).resolve() != client["_path"].resolve():
        raise RuntimeError("Prepared client path does not match registry")
    artifacts = host.bundle_artifacts(args.bundle, "gtmb")
    return server, client, launch, helper, artifacts


def main():
    args = arguments()
    if args.remote_linux:
        from dedicated_construction_remote import run_client

        return run_client(args)
    server, client, launch, helper, artifacts = verification(args)
    server_root, client_root = server["_path"], client["_path"]
    candidate = next(item for item in artifacts if item["modId"] == "gtmb")
    run = str(uuid.uuid4())
    report = {
        "runId": run, "status": "PLANNED", "transport": "registered dedicated localhost TCP",
        "server": str(server_root), "client": str(client_root), "heapMiB": 4096,
        "artifacts": artifacts, "actor": client_qa.ACTOR_UUID, "control": "server-owned exact world and console",
    }
    if not args.execute:
        print(json.dumps(report, indent=2, ensure_ascii=False))
        return 0
    output = args.evidence.resolve() / run
    output.mkdir(parents=True, exist_ok=False)
    host.write(output / "owner.json", {"runId": run, "module": "gtmb"})
    host.write(output / "plan.json", report)
    server_process, client_process, world = None, None, None
    business_ok = False
    options = client_root / "options.txt"
    option_bytes = options.read_bytes() if options.is_file() else b""
    server_log = output / "server-console.log"
    cleanup = report["cleanup"] = {}

    def running():
        return any(process is not None and process.poll() is None for process in (server_process, client_process))

    def stop_client():
        cleanup["clientForced"] = host.stop_owned_process(
            client_process, lambda: host.write(output / "stop.json", {"runId": run}), timeout=30)

    def stop_server():
        def graceful():
            server_process.stdin.write(b"stop\n")
            server_process.stdin.flush()
        cleanup["serverForced"] = host.stop_owned_process(server_process, graceful, timeout=90)

    def remove_helper(path):
        if running():
            raise RuntimeError("Retain the helper until the owned process has stopped")
        if host.sha(path) != host.sha(helper):
            raise RuntimeError("Helper no longer owns the installed file")
        path.unlink()

    def retire_world():
        if world is None:
            return
        native = output / "server-result.json"
        verified_restore = business_ok
        if native.is_file() and not running():
            facts = host.read(native)
            verified_restore = (facts.get("runId") == run and facts.get("actor") == client_qa.ACTOR_UUID
                                and facts.get("restored") is True)
        if running() or (not verified_restore and list(output.glob("actor-*.snbt"))):
            for root in (server_root, client_root):
                host.write(root / ".testlab-host/business-recovery-pending.json",
                           {"runId": run, "world": str(world), "evidence": str(output)})
            cleanup["worldRetained"] = str(world)
            return
        client_qa.delete_world(world, server_root, run)
        cleanup["worldDeleted"] = True

    try:
        with contextlib.ExitStack() as stack:
            server_owner, server_lock = stack.enter_context(host.lease(server_root, run, output, running))
            client_owner, client_lock = stack.enter_context(host.lease(client_root, run, output, running))
            for root, side in ((server_root, "server"), (client_root, "client")):
                files = preparation.changes(root, "gtmb", client=side == "client")
                if side == "server":
                    diagnostics = host.unredirected(root / "config/gtmb-diagnostics.cfg")
                    files.append({"path": str(diagnostics), "module": "gtmb", "category": "diagnostics",
                                  "properties": {"detailedCheckpoints": ("B", "true")},
                                  "originalSHA256": host.sha(diagnostics) if diagnostics.is_file() else None,
                                  "reason": "Temporary stage timings for dedicated construction"})
                stack.enter_context(preparation.prepared(root, files, run, output / (side + "-config"), running))
                stack.enter_context(host.installed(root, artifacts, output / (side + "-jars"), extra_alive=running))
            world = client_qa.create_world(server_root, run)
            stack.callback(retire_world)
            values = host.properties(server_root / "server.properties")
            values.update({"level-name": world.name, "level-type": "FLAT", "level-seed": "61312138", "online-mode": "false",
                           "server-ip": "127.0.0.1", "enable-query": "false", "enable-rcon": "false",
                           "op-permission-level": "2", "white-list": "true", "spawn-protection": "0"})
            server_settings = {
                "server.properties": ("\n".join(k + "=" + v for k, v in values.items()) + "\n").encode(),
                "ops.json": b"[]",
                "whitelist.json": json.dumps([{"uuid": client_qa.ACTOR_UUID, "name": client_qa.ACTOR}]).encode(),
            }
            for name, absent in (("usercache.json", b"[]"), ("usernamecache.json", b"{}")):
                path = server_root / name
                server_settings[name] = path.read_bytes() if path.is_file() else absent
            stack.enter_context(settings(server_root, server_settings, output / "server-settings", running))
            stack.enter_context(settings(client_root, {
                "options.txt": option_bytes + b"\nfullscreen:false\npauseOnLostFocus:false\nsoundCategory_master:0.0\nrenderDistance:3\n"
            }, output / "client-settings", running))
            host_helper = server_root / "mods/miaotest-host-client-qa.jar"
            if host_helper.exists():
                raise FileExistsError("Server environment helper already exists")
            shutil.copy2(helper, host_helper)
            stack.callback(remove_helper, host_helper)

            native_flags = ["-Dgtmb.testlab.dedicatedConstruction=true",
                            "-Dmiaotest.host.actorUuid=" + client_qa.ACTOR_UUID,
                            "-Dmiaotest.host.runId=" + run, "-Dmiaotest.host.receiptDir=" + str(output)]
            console = stack.enter_context(server_log.open("wb"))
            server_process = subprocess.Popen(
                [str(server["server_java"]), "-Xms1G", "-Xmx4G", "-Djava.awt.headless=true",
                 *native_flags, "-Dmiaotest.host.environment=true", "-Dmiaotest.host.worldPath=" + str(world),
                 "@java9args.txt", "-jar", "lwjgl3ify-forgePatches.jar", "nogui"],
                cwd=server_root, stdin=subprocess.PIPE, stdout=console, stderr=subprocess.STDOUT,
                creationflags=subprocess.CREATE_NO_WINDOW)
            stack.callback(stop_server)
            server_owner["child"] = host.identity(server_process.pid)
            host.write(server_lock, server_owner)
            until = time.monotonic() + args.timeout
            while time.monotonic() < until and server_process.poll() is None:
                if "Done (" in server_log.read_text(encoding="utf-8", errors="replace"):
                    break
                time.sleep(0.25)
            else:
                raise RuntimeError("Owned dedicated server did not initialize")
            host.require_memory()
            api, desktop, startup = host.create_private_desktop("MiaoHost-gtmb-dedicated-" + run)
            stack.callback(api.CloseDesktop, desktop)
            report["privateDesktop"] = startup.lpDesktop
            command = client_qa.command_with(launch, {"--username": client_qa.ACTOR,
                "--uuid": client_qa.ACTOR_UUID, "--width": "1280", "--height": "720"})
            command = [value for value in command if not value.startswith("-Xmx")]
            command[1:1] = ["-Xmx4G", *native_flags, "-Dmiaotest.host.port=" + values["server-port"]]
            client_log = stack.enter_context((output / "client-console.log").open("wb"))
            client_process = subprocess.Popen(command, cwd=client_root, stdout=client_log,
                stderr=subprocess.STDOUT, startupinfo=startup, creationflags=subprocess.CREATE_NO_WINDOW)
            stack.callback(stop_client)
            client_owner["child"] = host.identity(client_process.pid)
            host.write(client_lock, client_owner)
            client_process.wait(timeout=max(60, int(until - time.monotonic())))
            client_result = host.read(output / "client-result.json")
            server_result = host.read(output / "server-result.json")
            report.update(clientResult=client_result, serverResult=server_result)
            if (client_process.returncode != 0 or not client_result.get("passed") or not server_result.get("passed")
                    or not server_result.get("restored") or not all(
                        result.get("runId") == run and result.get("artifact", {}).get("jarSha256") == candidate["sha256"]
                        for result in (client_result, server_result))):
                raise RuntimeError("Dedicated business or artifact assertions failed")
            business_ok = True
        environment = host.read(output / "environment.json")
        if (environment.get("policyOwnsWorld") is not True or environment.get("registered") is not False
                or environment.get("serverStopped") is not True or cleanup.get("clientForced")
                or cleanup.get("serverForced") or not cleanup.get("worldDeleted")):
            raise RuntimeError("Native environment and owned world cleanup did not complete")
        report["status"] = "PASS"
    except Exception as error:
        report.update(status="FAIL", error=str(error))
    finally:
        report["finishedAt"] = host.stamp()
        host.write(output / "report.json", report)
    print(json.dumps({"runId": run, "status": report["status"], "evidence": str(output)}, ensure_ascii=False))
    return 0 if report["status"] == "PASS" else 2


if __name__ == "__main__":
    raise SystemExit(main())
