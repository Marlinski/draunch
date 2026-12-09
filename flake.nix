{
  # Draunch's build environment: JDK, Gradle, Android SDK + NDK, cargo-ndk.
  # Rust itself comes from rustup (rust-toolchain.toml). Enter with direnv (.envrc) or `nix develop`.
  description = "Draunch launcher";

  inputs.nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";

  outputs = { nixpkgs, ... }:
    let
      pkgs = import nixpkgs {
        system = "x86_64-linux";
        config = { allowUnfree = true; android_sdk.accept_license = true; };
      };
      ndk = "28.2.13676358";
      buildTools = "36.0.0";
      android = pkgs.androidenv.composeAndroidPackages {
        platformVersions = [ "36" ];
        buildToolsVersions = [ buildTools ];
        includeNDK = true;
        ndkVersions = [ ndk ];
        includeEmulator = false;
        includeSystemImages = false;
        includeSources = false;
      };
      sdk = "${android.androidsdk}/libexec/android-sdk";
    in {
      devShells.x86_64-linux.default = pkgs.mkShell {
        packages = [ pkgs.jdk17 pkgs.gradle pkgs.cargo-ndk android.androidsdk ];
        ANDROID_HOME = sdk;
        ANDROID_SDK_ROOT = sdk;
        ANDROID_NDK_HOME = "${sdk}/ndk/${ndk}";
        JAVA_HOME = pkgs.jdk17.home;
        # the SDK in the Nix store is read-only: use its aapt2 instead of letting Gradle fetch one
        GRADLE_OPTS = "-Dorg.gradle.project.android.aapt2FromMavenOverride=${sdk}/build-tools/${buildTools}/aapt2";
      };
    };
}
