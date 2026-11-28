# PcPrint: notes for agents

- Never run `m`/`lunch`/soong here to test: `tools/typecheck.sh` (core alone, then core + UI against a previous
  build's jars) and `python3 -m unittest discover -s tools -p check_strings.py`. Keep JVMs at -Xmx1.5g or less
  and wrap heavy tools in `systemd-run --user --scope -p MemoryMax=2G`.
- The project stopped writing new tests (the owner's decision): verify on the host with the tools above and in
  the VM. Do not add a tests/ dir.
- Protocol logic goes in `core/` (plain Kotlin, no Android: IPP codec and client, job planning, PWG/Apple
  raster, eSCL, DNS-SD records, addresses, scan planning, shortcuts). `src/` wires Android (NsdManager, USB
  host, PrintService, PdfRenderer, MediaStore) and draws with Compose like PcFiles.
- Tables over if/else: problem texts (`Texts`), menus and dialogs by class (`Menus.kt`, `Dialogs.kt`), format
  rules (`JobPlanner.FORMAT_RULES`), sheet-back transforms (`SheetBack`), error rules (`DeviceErrors`), the
  command table in `MainViewModel`, `Shortcuts`. Names start with an English verb or prefix.
- UI text: pt-BR in `res/values-pt`, English in `res/values`; what happened and what to do, one or two short
  sentences, no em dash, no design explanations, no jargon. `tools/check_strings.py` checks parity and dashes.
- Transports: `HttpTransport` (core) with `SocketTransport` (TCP/TLS, certificates pinned on first use) and
  `UsbIppConnection` (src, one keep-alive HTTP channel per IPP-USB interface). Everything above them is the
  same for network and USB.
- Printer drivers: CUPS in the `printers` container of PcTerminal's `pc-containerd` (the app is android.uid.system
  for it). Scripts and parsers in `core/drivers/` (`CupsSetup`, `Drivers`, `DeviceIds`, `AptProgress`); the
  container client copies PcTerminal's JSON line protocol. USB printers reach CUPS through `UsbBridge` (loopback
  port per printer), never by passing the device into the container.
- Saved scans go through MediaStore of the running user (HSUM: user 10); never hardcode /storage paths.
- No third-party code: AOSP's BuiltInPrintService and CUPS are protocol references only, nothing is copied.
- README in English, ending with the Credits section. Commits: no AI attribution lines.
