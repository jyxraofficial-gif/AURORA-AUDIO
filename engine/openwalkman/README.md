# OpenWalkman playback core (vendored source)

This directory vendors the complete upstream `wm-player` Rust crate from
ExelecAKL/OpenWalkman at commit `cbe6d2b00ecd3d48089c2d7d3a9eb2deb99a33ae`.

It contains the original Symphonia-backed audio decoder, DSF/DFF DSD stream
handling, seekable stream abstraction, queue helpers, and tag handling.

Upstream license: MIT (see LICENSE).

This is an isolated source import, not yet the active Android playback backend.
The upstream Android output implementation lives in OpenWalkman's separate
`native` crate and is coupled to its NativeActivity/eframe application. It
must be adapted behind a Velora JNI/service boundary before it can safely
replace the current Android Media3 service. Do not remove the current backend
until that bridge and Android lifecycle integration are in place.
