# PcPrint ("Printers & scanners")

Printing and scanning for LineageOS for PCs (`lineage_pc_x86_64`): driverless first, with optional printer drivers for printers that need one. Kotlin + Jetpack Compose +
Material 3 (wallpaper colors), package `org.lineageos.pcprint`, a privileged platform-signed app in `system_ext`.

![Printers and scanners found on the network.](docs/screenshots/01-printers.png)
![Optional printer drivers, for printers that need one.](docs/screenshots/02-printer-drivers.png)

| Part | Where | What |
|---|---|---|
| `PcPrint` | `src/`, `res/`, `etc/` | the print service and the "Printers & scanners" app (`android_app`, `platform_apis`, `certificate: "platform"`, `privileged`) |
| `PcPrintCore` | `core/` | the protocols in plain Kotlin (no Android): IPP, PWG raster, Apple raster, eSCL, DNS-SD records |

It replaces AOSP's Default Print Service (`overrides: ["BuiltInPrintService"]`), which finds the same printers:
with both, each printer would show twice in the print dialog.

## What it does

### Printing, in every app

`PcPrintService` is an Android `PrintService`: it shows up in Settings > Printing and in the print dialog of every
app (Chrome, Files, the PDF viewer, Office apps...).

- **Finds printers** on the network by DNS-SD over mDNS (`_ipp._tcp`, `_ipps._tcp`, through `NsdManager` and its
  service info callbacks, which give the addresses and the TXT record and say when a printer goes away), on USB
  (IPP over USB, see below), and printers added by address in the app.
- **Asks the printer** what it can do (Get-Printer-Attributes with `all` and `media-col-database`) and gives the
  print dialog its paper sizes (PWG self-describing names to Android sizes, unknown sizes by their measures), the
  smallest margins (`media-*-margin-supported`), resolutions, color or black and white, two-sided (long and short
  edge), copies and orientation (pages come in the orientation chosen in the dialog; printers turn PDF pages to
  fit the paper, and the rasterizer turns raster pages itself). Quality (draft, normal, high) is in the
  dialog's "More options" (`AdvancedOptionsActivity`), since Android's dialog has no field for it.
- **Sends the job** as PDF when the printer takes `application/pdf`. Otherwise it renders the PDF with
  `PdfRenderer` into PWG raster (`image/pwg-raster`, PWG 5102.4) or Apple raster (`image/urf`), at the resolution
  the quality asks for, in color (`srgb_8`, `SRGB24`) or gray (`sgray_8`, `W8`), page by page in 256-row bands
  (a 600 dpi page never needs the whole bitmap). Pages are fitted to the paper and turned when their orientation
  differs. Back sides of two-sided raster jobs are flipped or rotated as the printer asks
  (`pwg-raster-document-sheet-back`, URF `DM1` to `DM4`). Copies of a PDF are made by the printer
  (`copies`); copies of a raster job are in the stream itself, since many printers ignore `copies` for raster
  (with a blank back side between copies of an odd two-sided document).
- **Follows the job** (Get-Job-Attributes every 2 s) and shows it in Android's print notification: preparing,
  sending, printing, blocked with the printer's problem (out of paper, jam, door open, out of ink...), done,
  canceled or failed with a short reason. Cancel in the notification sends Cancel-Job.

### The app

The launcher entry "Printers & scanners" ("Impressoras e scanners"), a desktop window like Files: the printers and
scanners on the left with a status dot, the selected one on the right.

- **Printer**: name, model, location, state, problems as banners (errors in red, warnings in amber), ink and toner
  levels (`marker-names`, `marker-colors` as color swatches, `marker-levels`, `marker-low-levels`), the current
  queue (Get-Jobs `not-completed`, each job can be canceled), and what it can do (connection and address, color,
  two-sided, paper sizes, document formats, resolutions, copies). **Print test page** draws a one-page PDF
  (frame at the printable edge, color bars, gray steps, fine lines, text sizes, printer, paper and date) and sends
  it the same way the print service does. **Printer web page** opens `printer-more-info` or the record's
  `adminurl`. The state refreshes every 5 s while shown.
- **Add printer** (also Settings > Printing > Add printer): an address such as `192.168.0.20`, `printer.local:631`,
  `ipp://host/ipp/print`, `ipps://host:443/ipp/print` or `[fe80::1]`. Without a path the app tries `/ipp/print`,
  `/ipp/printer`, `/ipp` and `/`; without `ipp://` or `ipps://` it tries plain IPP and then IPP over TLS. The printer must answer Get-Printer-Attributes before it is added. Added printers
  can be removed.
- **Scanner** (eSCL, also called AirScan): found by DNS-SD (`_uscan._tcp`, `_uscans._tcp`) and on IPP-over-USB
  printers whose eSCL server answers. Settings: source (glass, document feeder, both sides), color, gray or black
  and white, resolution (the scanner's list), area (whole glass, A4, Letter, A5, 10 x 15 cm, or an area marked by
  dragging on the preview) and how to save (one PDF, or one JPEG or PNG per page). **Preview** scans the whole
  glass at 75 dpi. **Scan** adds pages (all the feeder holds, one from the glass); pages can be opened large,
  reordered, rotated and deleted (buttons on hover, right-click menu, keyboard). **Save** writes to
  `Documents/Scans` (PDF) or `Pictures/Scans` (images) through MediaStore for the user the app runs as, and offers
  to open the result; **Share** sends them to another app without keeping a copy.
- **Certificates**: printers sign their own TLS certificates, so a CA check would refuse every one. The app pins
  the certificate a printer shows the first time (SHA-256, per host and port) and refuses a different one later
  until the person chooses **Trust** in the banner.

### Printer drivers (optional)

Printers that only work with a driver (older USB printers, PCL or PostScript only, GDI printers) get one from
CUPS and the drivers Debian packages, installed on request in a Linux container of PcTerminal's `pc-containerd`.
The page "Printer drivers" ("Drivers de impressora", at the bottom of the sidebar and in the ⋮ menu):

- **Install drivers** downloads Debian (stable) from images.linuxcontainers.org, checks its SHA-256, has
  `pc-containerd` create the container `printers`, starts it and installs `cups`, `cups-client`, `cups-filters`,
  `ghostscript` and `printer-driver-all` (Gutenprint, foo2zjs, splix, HPCUPS and the rest), then `hplip`,
  `foomatic-db-compressed-ppds`, `openprinting-ppds`, `printer-driver-cups-pdf` and `poppler-utils` when the
  release has them. Then the receipt printer driver: Debian has none for the 58 and 80 mm ESC/POS rolls
  (Zijiang, Xprinter, "POS58"/"POS80"), so the zj-58 project's CUPS filter `rastertozj` is built from one
  pinned commit with a compiler that is removed again, and its PPDs are installed as "Receipt printer 58mm" and
  "Receipt printer 80mm" (default page 297 mm long, cutter on, cut at the end of the job). Progress comes from
  apt's status lines. About 1 GB.
- **Paper sizes** CUPS does not have in its table (a PPD's rolls) reach the print dialog with their measures:
  CUPS names them `custom_WxHmm_WxHmm`, and only the ranges `custom_min_...`/`custom_max_...` are left out.
- CUPS listens on the loopback only, on port 8631 (`Listen 127.0.0.1:8631`, no `Browsing`), so nothing on the
  network sees it. Containers share the host network, so its queues are ordinary IPP printers for the print
  service: they show up in every app's print dialog with their names, and the app's printer pages work for them
  (state, queue, test page). The container has no init system: the app starts `cupsd` when the port does not
  answer (at every start of the app or the print service).
- **Add a printer with a driver**: choose a USB printer that needs a driver (USB printer class without IPP over
  USB; its IEEE 1284 device id is read with GET_DEVICE_ID), a raw (`_pdl-datastream._tcp`, port 9100), LPD
  (`_printer._tcp`) or IPP printer found on the network, or type an address (raw printing on port 9100 unless
  another port is given); then the driver (`lpinfo -m`, searchable, with `lpinfo --device-id` suggestions first);
  then the name. The app runs `lpadmin -p ... -E -v ... -m ...`, `cupsenable` and `cupsaccept`.
- **USB printers stay with Android.** The container never sees the USB device: for each USB printer with a queue
  the app listens on a loopback port (9101 and up) and copies what CUPS sends there (`socket://127.0.0.1:<port>`)
  to the printer's bulk OUT endpoint, and the printer's answers back. Handing `/dev/bus/usb` to the container
  would not work: its uids are not root on the host, and Android's USB service would fight CUPS' usb backend over
  the device. The bridge runs in the app's process, which is alive while a job is sent and followed.
- **Open the CUPS page** (advanced) opens CUPS' own web page at `http://127.0.0.1:8631/`.
- **Remove drivers** deletes the container with its queues. The space it takes is shown.

The app runs as `android.uid.system`, which `pc-containerd` trusts; commands run as the container's root on a pty
(`exec` with `pty`), each ending with a mark of its exit status, since the protocol reports none.

### Keyboard and mouse

| Keys | What |
|---|---|
| F5, Ctrl+R | Refresh: look again on the network and USB, read the shown device again |
| Ctrl+N | Add printer |
| Ctrl+P | Print test page |
| Shift+Delete | Remove the added printer |
| Ctrl+Shift+Enter | Preview |
| Ctrl+Enter | Scan (one more page) |
| Ctrl+S, Ctrl+Shift+S | Save, Share |
| Delete, Ctrl+Left, Ctrl+Right, Ctrl+Shift+R | Delete, move back, move forward, rotate the selected page |
| Alt+Up, Alt+Down | Previous, next printer or scanner |
| F1 | Keyboard shortcuts |

Right-click works on printers, scanners, pages and queued jobs.

## How it works

```
core/  http/   HttpWire (HTTP/1.1: Content-Length, chunked, EOF), SocketTransport (TCP, TLS + PinnedTrustManager)
       ipp/    Ipp (RFC 8010 encoding, collections), IppClient (Get-Printer-Attributes, Print-Job, Get-Job-Attributes,
               Get-Jobs, Cancel-Job), PrinterDescription, Media (PWG names), StateReasons, JobPlanner (format,
               ticket, raster plan, page sequence, back side transforms)
       raster/ Raster (row compression shared by PWG raster and Apple raster, both writers, pixel rows)
       escl/   Escl (ScannerCapabilities, ScannerStatus, ScanSettings, ScanJobs and NextDocument)
       Devices (endpoints, DNS-SD records grouped by UUID, typed addresses), Scanning (choices, regions, pages)
src/   net/NetworkDiscovery (NsdManager), usb/UsbPrinters (IPP over USB), Connections, PrinterStatus,
       print/ (PcPrintService, Capabilities, JobSender, AdvancedOptionsActivity), render/ (PdfRasterizer, TestPage),
       scan/ (ScanJobs, ScanOutput), ShareProvider, MainViewModel, ui/ (Compose)
```

**IPP over USB**: a printer exposes interfaces of class 7 (printer), subclass 1, protocol 4; each carries one HTTP
connection on its bulk endpoints, and the printer's IPP server and eSCL server answer there at `localhost`. The app
claims every such interface (detaching `usblp`, which only binds protocols 1 to 3 anyway), selects the alternate
setting, and keeps one keep-alive HTTP channel per interface; requests wait for a free channel, so printing and
status reads can run side by side. It grants itself the device (`UsbManager.grantPermission`, `MANAGE_USB`), so no
dialog asks. USB printers are listed when plugged in and leave when unplugged.

**Endpoints**: a printer that announces `_ipps` and `_ipp` is reached over TLS first; when that address does not
answer the other one is tried, and the one that worked is used first next time. A changed certificate is never
skipped silently.

**Local network**: Android 17 blocks LAN addresses to apps without `ACCESS_LOCAL_NETWORK`; PcPrint holds it from
the first start (`etc/default-permissions-pcprint.xml`).

## Checking on the host

No Android build is needed for these (the project does not add new tests):

```
tools/typecheck.sh                                         # core alone, then core + UI against out/ jars
python3 -m unittest discover -s tools -p check_strings.py  # texts: both languages, placeholders, no em dash
```

Keep the machine free: `systemd-run --user --scope -p MemoryMax=2G tools/typecheck.sh` (the compiler runs with
`-Xmx1536m`).

In the VM: open Printers & scanners, add a printer by address, print a test page, scan; print from any app and
watch the print notification. An IPP Everywhere printer can be simulated on another machine with CUPS'
`ippeveprinter` (and a scanner with `airscan` test tools or any eSCL scanner on the LAN).

## Build integration

- `device.mk`: `PRODUCT_PACKAGES += PcPrint` (it pulls `privapp-permissions-pcprint.xml` and
  `default-permissions-pcprint.xml`, and replaces `BuiltInPrintService`).
- `local_manifest.xml`: `<project path="packages/apps/PcPrint" name="android_packages_apps_PcPrint" remote="pc"
  revision="lineage-24.0" />`.
- The app is `android.uid.system` (`system_app`), for `pc-containerd`. No new SELinux rules: `system_app` already
  connects to `pc-containerd` (PcTerminal's policy) and may use the network and USB host devices.
- Printer drivers need PcTerminal's `pc-containerd` in the build (it is, in `device.mk`). Without it the drivers
  page says so and everything else works.

## Limits

- Without the optional drivers, only driverless printers (IPP Everywhere, AirPrint, Mopria, IPP over USB).
- Printers that ask for a login (IPP authentication) are refused with a message; the app has no login prompt.
- Scanners: eSCL only (no SANE, no WSD scanning). Scanners that only offer PDF are split into PNG pages so each
  page can be moved and rotated.

## License

Apache License 2.0, see [LICENSE](LICENSE). Copyright 2026 Mateus Seiboth. Third-party code keeps its own
license (see Credits).

## Credits

This app is part of LineageOS for PCs and builds on:

- [LineageOS](https://lineageos.org) ([GitHub](https://github.com/LineageOS)): the platform and build tree.
- [The Android Open Source Project](https://source.android.com): the print framework, `NsdManager`, the USB host
  API, `PdfRenderer` and `PdfDocument`, the Kotlin compiler and the Jetpack Compose, AndroidX and Material icons
  prebuilts it is built with. AOSP's BuiltInPrintService was read as a reference for how a print service talks to
  the print spooler; no code was taken from it.
- [CUPS](https://openprinting.github.io/cups/), [OpenPrinting](https://openprinting.github.io) and the
  [Debian](https://www.debian.org) printer driver packages, installed unchanged in the optional container; nothing
  of them is in this repository.
- [zj-58](https://github.com/klirichek/zj-58) (BSD-2-Clause): the `rastertozj` CUPS filter and the 58/80 mm PPDs
  for receipt printers, fetched at one pinned commit and built in the optional container; nothing of it is in
  this repository.
- The specifications it implements: IETF [RFC 8010](https://www.rfc-editor.org/rfc/rfc8010) and
  [RFC 8011](https://www.rfc-editor.org/rfc/rfc8011) (IPP/1.1), the [PWG](https://www.pwg.org) IPP Everywhere,
  PWG raster (5102.4) and media names (5101.1) standards, the USB-IF IPP over USB specification, and the
  [Mopria](https://mopria.org) eSCL specification. The [CUPS](https://openprinting.github.io/cups/) documentation
  was the reference for the Apple raster page header; no code was taken from it.

Thanks to everyone behind these projects.
