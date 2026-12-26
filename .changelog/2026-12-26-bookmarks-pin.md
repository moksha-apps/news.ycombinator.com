# Build Saved against the current bookmark checkout

Pin the packaging script and setup guide to `9597d55030f97fc5ba3ce8aff7470a01834aca79`. The service source tree is identical to the previous pin. The default workspace build previously rejected the newer documentation commit.

The default Dev build passed without a directory override. All 31 source tests and 90 service checks passed. The APK signature verified and its bundled library matched both the generated module and the packaged digest. No device session was required to check the build pin.
