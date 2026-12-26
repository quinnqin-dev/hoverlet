# Third-party notices

**Status: LICENSE TEXTS AND DEBUG PACKAGE VERIFIED; FINAL RELEASE VERIFICATION INCOMPLETE.** The Apache License 2.0 text and OkHttp Public Suffix List notice were checked against the Debug APK and cached OkHttp artifact. The full BSD-3-Clause and MPL-2.0 texts are included under `app/src/main/assets/licenses/`; the BSD text matches its cited Protocol Buffers license commit, and the MPL text byte-matches SPDX License List Data v3.29.0 at commit `31ba1a50e5397e00a304dbadc76531740e89ee48`. OkHttp's exact PSL snapshot is pinned to the OkHttp source history and matches the 4.12.0 dependency and Debug APK. AndroidX DataStore 1.1.7 release source identifies `com.google.protobuf:protobuf-javalite:4.28.2` as the declared repackaging input and records its package relocation. All 523 normalized classfiles match the published upstream binary. The POM's BSD-3-Clause declaration, complete license notice, and Debug APK asset are independently verified. No Release APK exists because no Gradle Release signing configuration or Release build/signing operation has been authorized or performed; final Release packaging and notice inspection remain NOT TESTED.

The resolved Release runtime dependency coordinates are listed in [`docs/DEPENDENCY_LICENSE_INVENTORY.tsv`](docs/DEPENDENCY_LICENSE_INVENTORY.tsv). Dependency metadata and packaged materials are distinct: the notice below records the separate MPL-2.0 terms for OkHttp's Public Suffix List data, which are not OkHttp's Maven POM license.

## Apache License 2.0

The Debug APK contains five byte-identical AndroidX license entries. The OkHttp 4.12.0 POM also declares Apache License 2.0. One complete copy of the license text follows; it was extracted from `META-INF/androidx/annotation/annotation/LICENSE.txt` in the built Debug APK. The `com.google.guava:listenablefuture:1.0` POM has no license declaration; the upstream Guava repository identifies the artifact family as Apache-2.0.

Official license: <https://www.apache.org/licenses/LICENSE-2.0>
                                 Apache License
                           Version 2.0, January 2004
                        http://www.apache.org/licenses/

   TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION

   1. Definitions.

      "License" shall mean the terms and conditions for use, reproduction,
      and distribution as defined by Sections 1 through 9 of this document.

      "Licensor" shall mean the copyright owner or entity authorized by
      the copyright owner that is granting the License.

      "Legal Entity" shall mean the union of the acting entity and all
      other entities that control, are controlled by, or are under common
      control with that entity. For the purposes of this definition,
      "control" means (i) the power, direct or indirect, to cause the
      direction or management of such entity, whether by contract or
      otherwise, or (ii) ownership of fifty percent (50%) or more of the
      outstanding shares, or (iii) beneficial ownership of such entity.

      "You" (or "Your") shall mean an individual or Legal Entity
      exercising permissions granted by this License.

      "Source" form shall mean the preferred form for making modifications,
      including but not limited to software source code, documentation
      source, and configuration files.

      "Object" form shall mean any form resulting from mechanical
      transformation or translation of a Source form, including but
      not limited to compiled object code, generated documentation,
      and conversions to other media types.

      "Work" shall mean the work of authorship, whether in Source or
      Object form, made available under the License, as indicated by a
      copyright notice that is included in or attached to the work
      (an example is provided in the Appendix below).

      "Derivative Works" shall mean any work, whether in Source or Object
      form, that is based on (or derived from) the Work and for which the
      editorial revisions, annotations, elaborations, or other modifications
      represent, as a whole, an original work of authorship. For the purposes
      of this License, Derivative Works shall not include works that remain
      separable from, or merely link (or bind by name) to the interfaces of,
      the Work and Derivative Works thereof.

      "Contribution" shall mean any work of authorship, including
      the original version of the Work and any modifications or additions
      to that Work or Derivative Works thereof, that is intentionally
      submitted to Licensor for inclusion in the Work by the copyright owner
      or by an individual or Legal Entity authorized to submit on behalf of
      the copyright owner. For the purposes of this definition, "submitted"
      means any form of electronic, verbal, or written communication sent
      to the Licensor or its representatives, including but not limited to
      communication on electronic mailing lists, source code control systems,
      and issue tracking systems that are managed by, or on behalf of, the
      Licensor for the purpose of discussing and improving the Work, but
      excluding communication that is conspicuously marked or otherwise
      designated in writing by the copyright owner as "Not a Contribution."

      "Contributor" shall mean Licensor and any individual or Legal Entity
      on behalf of whom a Contribution has been received by Licensor and
      subsequently incorporated within the Work.

   2. Grant of Copyright License. Subject to the terms and conditions of
      this License, each Contributor hereby grants to You a perpetual,
      worldwide, non-exclusive, no-charge, royalty-free, irrevocable
      copyright license to reproduce, prepare Derivative Works of,
      publicly display, publicly perform, sublicense, and distribute the
      Work and such Derivative Works in Source or Object form.

   3. Grant of Patent License. Subject to the terms and conditions of
      this License, each Contributor hereby grants to You a perpetual,
      worldwide, non-exclusive, no-charge, royalty-free, irrevocable
      (except as stated in this section) patent license to make, have made,
      use, offer to sell, sell, import, and otherwise transfer the Work,
      where such license applies only to those patent claims licensable
      by such Contributor that are necessarily infringed by their
      Contribution(s) alone or by combination of their Contribution(s)
      with the Work to which such Contribution(s) was submitted. If You
      institute patent litigation against any entity (including a
      cross-claim or counterclaim in a lawsuit) alleging that the Work
      or a Contribution incorporated within the Work constitutes direct
      or contributory patent infringement, then any patent licenses
      granted to You under this License for that Work shall terminate
      as of the date such litigation is filed.

   4. Redistribution. You may reproduce and distribute copies of the
      Work or Derivative Works thereof in any medium, with or without
      modifications, and in Source or Object form, provided that You
      meet the following conditions:

      (a) You must give any other recipients of the Work or
          Derivative Works a copy of this License; and

      (b) You must cause any modified files to carry prominent notices
          stating that You changed the files; and

      (c) You must retain, in the Source form of any Derivative Works
          that You distribute, all copyright, patent, trademark, and
          attribution notices from the Source form of the Work,
          excluding those notices that do not pertain to any part of
          the Derivative Works; and

      (d) If the Work includes a "NOTICE" text file as part of its
          distribution, then any Derivative Works that You distribute must
          include a readable copy of the attribution notices contained
          within such NOTICE file, excluding those notices that do not
          pertain to any part of the Derivative Works, in at least one
          of the following places: within a NOTICE text file distributed
          as part of the Derivative Works; within the Source form or
          documentation, if provided along with the Derivative Works; or,
          within a display generated by the Derivative Works, if and
          wherever such third-party notices normally appear. The contents
          of the NOTICE file are for informational purposes only and
          do not modify the License. You may add Your own attribution
          notices within Derivative Works that You distribute, alongside
          or as an addendum to the NOTICE text from the Work, provided
          that such additional attribution notices cannot be construed
          as modifying the License.

      You may add Your own copyright statement to Your modifications and
      may provide additional or different license terms and conditions
      for use, reproduction, or distribution of Your modifications, or
      for any such Derivative Works as a whole, provided Your use,
      reproduction, and distribution of the Work otherwise complies with
      the conditions stated in this License.

   5. Submission of Contributions. Unless You explicitly state otherwise,
      any Contribution intentionally submitted for inclusion in the Work
      by You to the Licensor shall be under the terms and conditions of
      this License, without any additional terms or conditions.
      Notwithstanding the above, nothing herein shall supersede or modify
      the terms of any separate license agreement you may have executed
      with Licensor regarding such Contributions.

   6. Trademarks. This License does not grant permission to use the trade
      names, trademarks, service marks, or product names of the Licensor,
      except as required for reasonable and customary use in describing the
      origin of the Work and reproducing the content of the NOTICE file.

   7. Disclaimer of Warranty. Unless required by applicable law or
      agreed to in writing, Licensor provides the Work (and each
      Contributor provides its Contributions) on an "AS IS" BASIS,
      WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or
      implied, including, without limitation, any warranties or conditions
      of TITLE, NON-INFRINGEMENT, MERCHANTABILITY, or FITNESS FOR A
      PARTICULAR PURPOSE. You are solely responsible for determining the
      appropriateness of using or redistributing the Work and assume any
      risks associated with Your exercise of permissions under this License.

   8. Limitation of Liability. In no event and under no legal theory,
      whether in tort (including negligence), contract, or otherwise,
      unless required by applicable law (such as deliberate and grossly
      negligent acts) or agreed to in writing, shall any Contributor be
      liable to You for damages, including any direct, indirect, special,
      incidental, or consequential damages of any character arising as a
      result of this License or out of the use or inability to use the
      Work (including but not limited to damages for loss of goodwill,
      work stoppage, computer failure or malfunction, or any and all
      other commercial damages or losses), even if such Contributor
      has been advised of the possibility of such damages.

   9. Accepting Warranty or Additional Liability. While redistributing
      the Work or Derivative Works thereof, You may choose to offer,
      and charge a fee for, acceptance of support, warranty, indemnity,
      or other liability obligations and/or rights consistent with this
      License. However, in accepting such obligations, You may act only
      on Your own behalf and on Your sole responsibility, not on behalf
      of any other Contributor, and only if You agree to indemnify,
      defend, and hold each Contributor harmless for any liability
      incurred by, or claims asserted against, such Contributor by reason
      of your accepting any such warranty or additional liability.

   END OF TERMS AND CONDITIONS


## OkHttp Public Suffix List notice

The built Debug APK contains `okhttp3/internal/publicsuffix/publicsuffixes.gz` and OkHttp 4.12.0's 218-byte `NOTICE`. The OkHttp Maven POM declares Apache-2.0; the notice separately states that this generated Public Suffix List data is subject to MPL-2.0.

The exact notice is also packaged at `app/src/main/assets/licenses/PUBLIC_SUFFIX_LIST_NOTICE.txt`. The full MPL-2.0 text is packaged at `app/src/main/assets/licenses/MPL-2.0.txt` and was copied from SPDX License List Data release v3.29.0 (published 2026-09-16): <https://github.com/spdx/license-list-data/blob/v3.29.0/text/MPL-2.0.txt>. Mozilla is the license steward; canonical MPL-2.0 reference: <https://www.mozilla.org/MPL/2.0/>.

MPL-2.0 section 3.2 requires the Covered Software's Source Code Form to be made available and recipients of Executable Form to be told how to obtain it. OkHttp's 218-byte notice identifies the source at <https://publicsuffix.org/list/public_suffix_list.dat>. The exact imported snapshot is retained in OkHttp's repository at the [PSL import commit `40cb04338da423f7f73e83025717652ed35b7896`](https://github.com/square/okhttp/tree/40cb04338da423f7f73e83025717652ed35b7896) (2023-04-22). Its [`public_suffix_list.dat`](https://github.com/square/okhttp/blob/40cb04338da423f7f73e83025717652ed35b7896/okhttp/src/test/resources/okhttp3/internal/publicsuffix/public_suffix_list.dat) is 246,016 bytes with SHA-256 `e8b273972eb5a70e888bd3e7d7c5b9b04e600a59d69def9136a74d70ae6fcdd3`; the generated [`publicsuffixes.gz`](https://github.com/square/okhttp/blob/40cb04338da423f7f73e83025717652ed35b7896/okhttp/src/main/resources/okhttp3/internal/publicsuffix/publicsuffixes.gz) is 41,394 bytes with SHA-256 `9af43e9995ec749e7a30eec4e5a87770d7e2027847084a07cca82060eff0c791`. Both files match their copies at the [`parent-4.12.0` source tag commit `4984568367caaf359b82c452bd28b5e192824d1c`](https://github.com/square/okhttp/tree/4984568367caaf359b82c452bd28b5e192824d1c). The generated resource also matches byte-for-byte across the cached OkHttp binary JAR, sources JAR, and rebuilt Debug APK. This pins the snapshot included by OkHttp; the Public Suffix List project's own upstream revision identifier is not recorded in OkHttp's notice. No Release APK has been built or inspected.

## BSD-3-Clause — DataStore external protobuf

The resolved Release runtime dependency is `androidx.datastore:datastore-preferences-external-protobuf:1.1.7`. Its Google Maven POM declares BSD-3-Clause and describes a repackaged proto-lite dependency; its SCM points to the AndroidX support repository. The resolved JAR is 1,048,830 bytes and its SHA-256 matches the Gradle module metadata (`fcb3f373cf743426c85ebb0d3cc644aefaf26f39b7fa55bb90238d41b689eca7`). It contains 523 repackaged `androidx.datastore.preferences.protobuf` classes. The published sources JAR is 261 bytes and contains only directory and manifest entries.

The authoritative AndroidX DataStore 1.1.7 release source commit `138ab1ac100fbea0a7fa8bb299fcb9b33abbd2f4` sets `protobuf = "4.28.2"` in `gradle/libs.versions.toml`; the `protobufLite` alias maps to `com.google.protobuf:protobuf-javalite` with `version.ref = "protobuf"`. The AndroidX repackaging module source commit `5a485915e197b6736c103167a08b89e3db2fbf38` configures relocation from `com.google.protobuf` to `androidx.datastore.preferences.protobuf`. These immutable source records identify the declared build input and package transformation. The relocated class entry sets match. After applying the documented namespace relocation to class references and qualified class-name strings, ASM 9.9 re-emitted identical classfiles for all 523 matching class entries. The published upstream binary has SHA-256 `dcbac0ae7a6ff7a751ca426bc49008f80c7a5d4ecde9d84750ca86dd2f614db3`. Maven Central also publishes a separate sources JAR with 159 Java entries (SHA-256 `2460a92938259e4441826e57638193d0bde9cb5cdd0dafd5367aacb833f9a971`). This verifies correspondence to the published upstream binary. A reproducible source build and a specific upstream source commit remain unverified. [Maven Central binary](https://repo.maven.apache.org/maven2/com/google/protobuf/protobuf-javalite/4.28.2/protobuf-javalite-4.28.2.jar) · [Maven Central sources](https://repo.maven.apache.org/maven2/com/google/protobuf/protobuf-javalite/4.28.2/protobuf-javalite-4.28.2-sources.jar)

The BSD-3-Clause distribution notice is independently established: the exact DataStore 1.1.7 POM declares BSD-3-Clause, and the full Protocol Buffers license asset includes `Copyright 2008 Google Inc. All rights reserved.`, all three BSD conditions, the disclaimer, and the generated-code paragraph. The rebuilt Debug APK contains `app/src/main/assets/licenses/BSD-3-Clause-DataStore.txt` byte-for-byte. Release APK notice packaging remains untested.

The full upstream Protocol Buffers `LICENSE` is packaged at `app/src/main/assets/licenses/BSD-3-Clause-DataStore.txt`. The copy is from the Protocol Buffers repository at commit `b79e03025205c47871f021088bc632c70af9512c` (2026-12-24). This commit is evidence for the license text and attribution only, not for the binary source revision.

Sources: [DataStore 1.1.7 POM](https://dl.google.com/dl/android/maven2/androidx/datastore/datastore-preferences-external-protobuf/1.1.7/datastore-preferences-external-protobuf-1.1.7.pom), [DataStore 1.1.7 Gradle module metadata](https://dl.google.com/dl/android/maven2/androidx/datastore/datastore-preferences-external-protobuf/1.1.7/datastore-preferences-external-protobuf-1.1.7.module), [AndroidX DataStore 1.1.7 version catalog](https://android.googlesource.com/platform/frameworks/support/+/138ab1ac100fbea0a7fa8bb299fcb9b33abbd2f4/gradle/libs.versions.toml), [AndroidX repackaging module build file](https://android.googlesource.com/platform/frameworks/support/+/5a485915e197b6736c103167a08b89e3db2fbf38/datastore/datastore-preferences-external-protobuf/build.gradle), and [Protocol Buffers LICENSE at the cited text-source commit](https://github.com/protocolbuffers/protobuf/blob/b79e03025205c47871f021088bc632c70af9512c/LICENSE). The license identifier is BSD-3-Clause; the dependency version is 1.1.7. The declared upstream build input is protobuf-javalite 4.28.2. No Protocol Buffers source commit is claimed as the exact source revision for the transformed binary.

## MPL-2.0 — Public Suffix List data

The complete Mozilla Public License Version 2.0 text is packaged at `app/src/main/assets/licenses/MPL-2.0.txt`. Authoritative source: SPDX License List Data v3.29.0 at immutable commit `31ba1a50e5397e00a304dbadc76531740e89ee48`, file `text/MPL-2.0.txt`: <https://github.com/spdx/license-list-data/blob/31ba1a50e5397e00a304dbadc76531740e89ee48/text/MPL-2.0.txt>. The authoritative file and local asset are byte-identical without normalization; both have SHA-256 `66a3107d5ad6a058aab753eaac2047ccb2ed0e39465dd0fe5844da3e300d5172`. SPDX release page: <https://github.com/spdx/license-list-data/releases/tag/v3.29.0>. Mozilla Foundation is the license steward; canonical license reference: <https://www.mozilla.org/MPL/2.0/>.

The exact 218-byte OkHttp 4.12.0 notice is separately packaged at `app/src/main/assets/licenses/PUBLIC_SUFFIX_LIST_NOTICE.txt`. Its SHA-256 is `8a9c58fbded5ea3474315e4a9824ca8b1486098a1a03e897e0b19419d5e1876a`; it matches the NOTICE in the OkHttp binary JAR, sources JAR, and Debug APK. The PSL source form and generated resource at OkHttp commit `40cb04338da423f7f73e83025717652ed35b7896` are both identical to their copies at the `parent-4.12.0` source tag commit `4984568367caaf359b82c452bd28b5e192824d1c`. The raw data file at the update commit is the corresponding source form retained by OkHttp; its upstream PSL project commit identifier was not recorded. The dependency version is 4.12.0; the license version is MPL-2.0.

## Debug package inspection

The rebuilt `app-debug.apk` (35,464,428 bytes) contains five AndroidX Apache-2.0 license files, OkHttp's Public Suffix List notice and `publicsuffixes.gz`, and the three app assets `assets/licenses/BSD-3-Clause-DataStore.txt`, `assets/licenses/MPL-2.0.txt`, and `assets/licenses/PUBLIC_SUFFIX_LIST_NOTICE.txt`. Each APK asset matches its local source file byte-for-byte; the MPL asset also matches the authoritative pinned SPDX source byte-for-byte. The packaged OkHttp PSL resource and notice each match their respective cached OkHttp binary and sources JAR entries. The APK also contains the current launcher resources, `brand_h_splash.png`, and the separately replaced `brand_splash.webp`; the active Android 12+ theme reference remains `brand_h_splash`. No Release APK or AAB has been built or signed.
