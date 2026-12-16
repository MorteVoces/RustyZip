# RustyPhoneRar (RPR)

The domain of discovering, inspecting, organizing, extracting, and losslessly compressing **Archives** on a mobile device.

## Language

### Archives & Contents

**Archive**:
A single container file that bundles one or more files or folders, optionally compressed or password-protected.
_Avoid_: Zip file, package, bundle

**Entry**:
A single file or directory recorded inside an **Archive**, identified by its internal relative path.
_Avoid_: Item, member, node, inner file

**Archive Format**:
The structural specification governing how an **Archive** is read or written (such as ZIP, 7Z, RAR, or TAR.GZ).
_Avoid_: Extension, file type, codec

**Compression Mode**:
The lossless policy governing the trade-off between speed and final **Archive** size without altering any source file bit-for-bit.
_Avoid_: Quality, level, preset

**Smart Lossless**:
The default **Compression Mode** that stores already-compressed media untouched while compressing other files losslessly.
_Avoid_: Fast mode, auto-compress

**Integrity Check**:
A lossless verification confirming that every **Entry** inside an **Archive** can be read without corruption.
_Avoid_: Validation, health check, scan

### Discovery & Organization

**Archive Catalog**:
The discovered collection of every **Archive** on device storage outside excluded system and hidden directories.
_Avoid_: Archive list, index, scan result

**Source Folder**:
The parent directory on device storage where a discovered **Archive** resides, used to group the **Archive Catalog**.
_Avoid_: Origin, parent path, group

**Destination Folder**:
The target directory chosen to receive newly created **Archives**, extracted **Entries**, or a **Batch Move**.
_Avoid_: Output path, target dir

**Batch Move**:
A single relocation of one or more selected files or **Archives** into one **Destination Folder**.
_Avoid_: Bulk transfer, mass move

**Conflict Policy**:
The rule applied when a **Batch Move** or extraction encounters an existing file with the same name—either **Auto-Rename** or overwrite.
_Avoid_: Collision handling, duplicate rule

**Auto-Rename**:
The default **Conflict Policy** that appends an incrementing numeric suffix to incoming filenames so existing files are never overwritten.
_Avoid_: Safe copy, dedupe

### Workflows & Preview

**Quick-Zip**:
A streamlined compression flow triggered when photos or files are shared into RustyPhoneRar from another application.
_Avoid_: Share zip, instant compress

**Staged File**:
A temporary local copy of a shared or externally opened file prepared so it can be read or packed into an **Archive**.
_Avoid_: Temp file, imported file

**Preview Cache**:
The bounded temporary storage holding extracted **Entries** so they can be opened immediately in external applications and reopened without re-extracting.
_Avoid_: Temp extract, viewer cache

**Archive Job**:
A cancellable compression or extraction operation tracked with live progress until completion or cancellation.
_Avoid_: Task, worker, process
