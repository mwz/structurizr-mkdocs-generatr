/*
 * Copyright 2024-2026 Michael Wizner and contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.mwz.structurizr.mkdocs

import cats.effect.IO
import cats.effect.kernel.Clock
import cats.effect.testkit.TestControl
import fs2.Stream
import fs2.io.file.Files
import fs2.io.file.Path
import fs2.io.file.PosixPermission.OwnerExecute
import fs2.io.file.PosixPermission.OwnerRead
import fs2.io.file.PosixPermissions
import munit.CatsEffectSuite

import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneOffset
import scala.concurrent.duration.*

class MkDocsTest extends CatsEffectSuite:
  val fixedTime = LocalDateTime.of(2024, 6, 13, 12, 0, 0)
  val fixedDuration = fixedTime.toEpochSecond(ZoneOffset.UTC).seconds
  val contentSuffix =
    """|
       |
       |<div style="font-size: small; font-style: italic;">
       |13/06/2024 @ 12:00
       |</div>""".stripMargin

  val tmpDir = ResourceTestLocalFixture("tmpDir", Files[IO].tempDirectory)

  override def munitFixtures = List(tmpDir)

  private def write(path: Path, content: String): IO[Unit] =
    Stream.emit(content).through(Files[IO].writeUtf8(path)).compile.drain

  private def withPermissions(path: Path, permissions: PosixPermissions)(test: IO[Unit]): IO[Unit] =
    assume(path.toNioPath.getFileSystem.supportedFileAttributeViews().contains("posix"))
    Files[IO].getPosixPermissions(path).flatMap { original =>
      Files[IO]
        .setPosixPermissions(path, permissions)
        .bracket(_ => test)(_ => Files[IO].setPosixPermissions(path, original))
    }

  test("write section hierarchy"):
    val basePath = tmpDir()
    val docsDir = basePath / "mkdocs"
    val conf = PathConfig(basePath.toNioPath, docsDir.toNioPath)

    val sections = SectionGroup(
      Some("Section Group"),
      Seq(Section(Some("Title"), "# Title\n\nContent", "index.md"))
    )
    val prog = MkDocs(conf, Clock[IO])
      .writeSectionHierarchy(Stream.emit(sections))

    TestControl
      .execute(prog)
      .flatMap(_.advanceAndTick(fixedDuration)) *>
      assertIO(Files[IO].walk(docsDir).compile.toList, List(docsDir, docsDir / "index.md")) *>
      assertIO(Files[IO].readUtf8(docsDir / "index.md").compile.string, "# Title\n\nContent" + contentSuffix)

  test("a successful rerun removes only obsolete pages that still match the generated Markdown"):
    val project = tmpDir()
    val config = Config(cli.CommandLineArgs(path = project.toNioPath, docsDir = "published"))
    val docs = config.path.docsPath.fs2Path
    val guides = project / "guides"
    val old = docs / "docs" / "old.md"
    val edited = docs / "docs" / "retired.md"
    val handWritten = docs / "notes.md"

    for
      _        <- Files[IO].createDirectory(guides)
      _        <- write(project / "workspace.dsl", "workspace {\n !docs guides\n}")
      _        <- write(project / "mkdocs.tmpl.yml", "site_name: Test")
      _        <- write(guides / "00-home.md", "# Home")
      _        <- write(guides / "old.md", "# Old")
      _        <- write(guides / "retired.md", "# Retired")
      _        <- Main.run(config)
      _        <- Files[IO].copy(old, handWritten)
      original <- Files[IO].readUtf8(old).compile.string
      _        <- write(edited, "Kept by hand")
      _        <- Files[IO].move(guides / "old.md", guides / "renamed.md")
      _        <- Files[IO].delete(guides / "retired.md")
      // A failure exporting diagrams must leave the retired pages available for a retry.
      _ <- write(project / ".published.generatr-state.json", "invalid")
      _ <- interceptIO[IOException](Main.run(config))
      _ <- assertIO(Files[IO].readUtf8(old).compile.string, original)
      _ <- Files[IO].delete(project / ".published.generatr-state.json")
      _ <- Main.run(config)
      _ <- assertIO(Files[IO].exists(old), false)
      _ <- assertIO(Files[IO].isRegularFile(docs / "docs" / "renamed.md"), true)
      _ <- assertIO(Files[IO].readUtf8(edited).compile.string, "Kept by hand")
      _ <- assertIO(Files[IO].readUtf8(handWritten).compile.string, original)
    yield ()

  test("writing individual sections and hierarchies is additive"):
    val project = tmpDir()
    val docs = project / "docs"
    val mkdocs = MkDocs(PathConfig(project.toNioPath, docs.toNioPath), Clock[IO])
    val published = Section(None, "# Site", "site.md")
    val extra = Section(None, "# Extra", "extra.md")
    val grouped = Section(None, "# Grouped", "grouped.md")
    for
      _ <- mkdocs.publishSite(Seq(published))(IO.unit)
      _ <- mkdocs.writeSections(Stream.emit(extra))
      _ <- mkdocs.writeSectionHierarchy(Stream.emit(SectionGroup(Some("Group"), Seq(grouped))))
      _ <- mkdocs.writeSections(Stream.empty)
      _ <- assertIO(Files[IO].isRegularFile(docs / published.filename), true)
      _ <- mkdocs.publishSite(Seq.empty)(IO.unit)
      _ <- assertIO(Files[IO].exists(docs / published.filename), false)
      _ <- assertIO(Files[IO].isRegularFile(docs / extra.filename), true)
      _ <- assertIO(Files[IO].isRegularFile(docs / grouped.filename), true)
    yield ()

  test("validate all page destinations before writing and keep both generations after a later failure"):
    val project = tmpDir()
    val docs = project / "docs"
    val mkdocs = MkDocs(PathConfig(project.toNioPath, docs.toNioPath), Clock[IO])
    val original = Section(None, "# Original", "original.md")
    val interim = Section(None, "# Interim", "interim.markdown")
    val blocked = Section(None, "# Blocked", "blocked.md")
    for
      _ <- mkdocs.publishSite(Seq(original))(IO.unit)
      _ <- Files[IO].createDirectory(docs / blocked.filename)
      _ <- interceptIO[IOException](mkdocs.publishSite(Seq(interim, blocked))(IO.unit))
      _ <- assertIO(Files[IO].isRegularFile(docs / original.filename), true)
      _ <- assertIO(Files[IO].exists(docs / interim.filename), false)
      failure = new IOException("Diagram export failed")
      error <- interceptIO[IOException](mkdocs.publishSite(Seq(interim))(IO.raiseError(failure)))
      _     <- IO(assertEquals(error, failure))
      _     <- assertIO(Files[IO].isRegularFile(docs / original.filename), true)
      _     <- assertIO(Files[IO].isRegularFile(docs / interim.filename), true)
      _     <- mkdocs.publishSite(Seq.empty)(IO.unit)
      _     <- assertIO(Files[IO].exists(docs / original.filename), false)
      _     <- assertIO(Files[IO].exists(docs / interim.filename), false)
      _     <- assertIO(Files[IO].isDirectory(docs / blocked.filename), true)
    yield ()

  test("retire a page through a stable output symlink and preserve one redirected outside the output"):
    val project = tmpDir()
    val docs = project / "docs"
    val real = docs / "real"
    val outside = project / "archived"
    val mkdocs = MkDocs(PathConfig(project.toNioPath, docs.toNioPath), Clock[IO])
    val stable = Section(None, "# Stable", "linked/stable.md")
    val retired = Section(None, "# Archived", "guides/old.md")
    for
      _ <- Files[IO].createDirectories(real)
      _ <- Files[IO].createSymbolicLink(docs / "linked", real)
      _ <- mkdocs.publishSite(Seq(stable, retired))(IO.unit)
      _ <- assertIO(Files[IO].isRegularFile(real / "stable.md"), true)
      _ <- Files[IO].move(docs / "guides", outside)
      _ <- Files[IO].createSymbolicLink(docs / "guides", outside)
      _ <- mkdocs.publishSite(Seq.empty)(IO.unit)
      _ <- assertIO(Files[IO].exists(real / "stable.md"), false)
      _ <- assertIO(Files[IO].isRegularFile(outside / "old.md"), true)
    yield ()

  test("retry cleanup after permission to inspect a retired page is restored"):
    val project = tmpDir()
    val docs = project / "docs"
    val guides = docs / "guides"
    val mkdocs = MkDocs(PathConfig(project.toNioPath, docs.toNioPath), Clock[IO])
    val retired = Section(None, "# Retired", "guides/retired.md")
    for
      _ <- mkdocs.publishSite(Seq(retired))(IO.unit)
      _ <- withPermissions(guides, PosixPermissions(OwnerRead)) {
        for
          canSearch <- Files[IO].isExecutable(guides)
          _         <- IO(assume(!canSearch, "The test needs a user subject to directory permissions"))
          _         <- interceptIO[IOException](mkdocs.publishSite(Seq.empty)(IO.unit))
        yield ()
      }
      _ <- assertIO(Files[IO].isRegularFile(docs / retired.filename), true)
      _ <- mkdocs.publishSite(Seq.empty)(IO.unit)
      _ <- assertIO(Files[IO].exists(docs / retired.filename), false)
    yield ()

  test("a retired directory can be moved away and replaced by a hand-written file"):
    val project = tmpDir()
    val docs = project / "docs"
    val writer = MkDocs(PathConfig(project.toNioPath, docs.toNioPath), Clock[IO])
    for
      _ <- writer.publishSite(Seq(Section(None, "# Retired", "guides/old.md")))(IO.unit)
      _ <- Files[IO].move(docs / "guides", project / "archive")
      _ <- write(docs / "guides", "written by hand")
      _ <- writer.publishSite(Seq.empty)(IO.unit)
      _ <- assertIO(Files[IO].readUtf8(docs / "guides").compile.string, "written by hand")
      _ <- assertIO(Files[IO].isRegularFile(project / "archive" / "old.md"), true)
    yield ()

  test("a page-level symlink cannot grant ownership of its target"):
    val project = tmpDir()
    val docs = project / "docs"
    val writer = MkDocs(PathConfig(project.toNioPath, docs.toNioPath), Clock[IO])
    val target = docs / "handbook.md"
    for
      _ <- Files[IO].createDirectory(docs)
      _ <- write(target, "written by hand")
      _ <- Files[IO].createSymbolicLink(docs / "linked.md", target)
      _ <- interceptIO[IOException](writer.publishSite(Seq(Section(None, "new page", "linked.md")))(IO.unit))
      _ <- writer.publishSite(Seq.empty)(IO.unit)
      _ <- assertIO(Files[IO].readUtf8(target).compile.string, "written by hand")
      _ <- assertIO(Files[IO].isSymbolicLink(docs / "linked.md"), true)
    yield ()

  test("invalid ownership paths fail before any obsolete page is removed"):
    val project = tmpDir()
    val docs = project / "docs"
    val writer = MkDocs(PathConfig(project.toNioPath, docs.toNioPath), Clock[IO])
    val page = Section(None, "# Keep", "keep.md")
    for
      _    <- writer.publishSite(Seq(page))(IO.unit)
      hash <- GeneratedFileState.checksum(docs / page.filename)
      _    <- write(
        docs / ".generatr-pages" / "files.json",
        s"""{"version":1,"files":{"keep.md":"$hash","../outside.md":"$hash"}}"""
      )
      _ <- interceptIO[IOException](writer.publishSite(Seq.empty)(IO.unit))
      _ <- assertIO(Files[IO].isRegularFile(docs / page.filename), true)
    yield ()

  test("reject colliding system filenames before writing any pages"):
    val project = tmpDir()
    val config = Config(cli.CommandLineArgs(path = project.toNioPath))
    val docs = project / "docs"
    val workspace =
      """workspace {
        |  model {
        |    softwareSystem "Order Service"
        |    softwareSystem "Order-Service"
        |  }
        |}""".stripMargin
    for
      _     <- write(project / "workspace.dsl", workspace)
      _     <- write(project / "mkdocs.tmpl.yml", "site_name: Test")
      error <- interceptIO[IOException](Main.run(config))
      _     <- IO(assert(error.getMessage.contains("order-service.md"), error.getMessage))
      _     <- assertIO(Files[IO].exists(docs / "index.md"), false)
      _     <- assertIO(Files[IO].exists(docs / ".generatr-pages" / "files.json"), false)
    yield ()

  test("a malformed manifest entry cannot cause cleanup to delete a current page"):
    val project = tmpDir()
    val docs = project / "docs"
    val writer = MkDocs(PathConfig(project.toNioPath, docs.toNioPath), Clock[IO])
    val page = Section(None, "# Keep", "guides/keep.md")
    val path = docs / page.filename
    for
      _    <- writer.publishSite(Seq(page))(IO.unit)
      hash <- GeneratedFileState.checksum(path)
      _    <- write(
        docs / ".generatr-pages" / "files.json",
        s"""{"version":1,"files":{"guides//keep.md":"$hash"}}"""
      )
      _ <- interceptIO[IOException](writer.publishSite(Seq(page))(IO.unit))
      _ <- assertIO(GeneratedFileState.checksum(path), hash)
    yield ()

  test("a read-only destination prevents earlier page writes"):
    val project = tmpDir()
    val docs = project / "docs"
    val writer = MkDocs(PathConfig(project.toNioPath, docs.toNioPath), Clock[IO])
    val first = Section(None, "new page", "first.md")
    val blocked = Section(None, "replacement", "blocked.md")
    val path = docs / blocked.filename
    for
      _ <- Files[IO].createDirectory(docs)
      _ <- write(path, "original")
      _ <- withPermissions(path, PosixPermissions(OwnerRead)) {
        for
          writable <- Files[IO].isWritable(path)
          _        <- IO(assume(!writable, "The test needs a user subject to file permissions"))
          _        <- interceptIO[IOException](writer.publishSite(Seq(first, blocked))(IO.unit))
        yield ()
      }
      _ <- assertIO(Files[IO].exists(docs / first.filename), false)
      _ <- assertIO(Files[IO].readUtf8(path).compile.string, "original")
    yield ()

  test("an output directory link cannot redirect page writes outside the site"):
    val project = tmpDir()
    val docs = project / "docs"
    val writer = MkDocs(PathConfig(project.toNioPath, docs.toNioPath), Clock[IO])
    val page = Section(None, "new page", "linked/nested/new.md")
    for
      _ <- Files[IO].createDirectory(docs)
      _ <- Files[IO].createSymbolicLink(docs / "linked", project)
      _ <- interceptIO[IOException](writer.publishSite(Seq(page))(IO.unit))
      _ <- assertIO(Files[IO].exists(project / "nested"), false)
    yield ()

  test("scripts and substituted documentation paths still allow obsolete pages to be removed"):
    val project = tmpDir()
    val config = Config(cli.CommandLineArgs(path = project.toNioPath))
    val guides = project / "guides"
    val docs = project / "docs"
    val workspace =
      """workspace {
        |  !const DIR guides
        |  !docs ${DIR}
        |  !script groovy {
        |    workspace.setDescription("Scripted description")
        |  }
        |}""".stripMargin
    for
      _ <- Files[IO].createDirectory(guides)
      _ <- write(project / "workspace.dsl", workspace)
      _ <- write(project / "mkdocs.tmpl.yml", "site_name: Test")
      _ <- write(guides / "00-home.md", "# Home")
      _ <- write(guides / "old.md", "# Old")
      _ <- Main.run(config)
      _ <- assertIO(Files[IO].exists(docs / "docs" / "old.md"), true)
      _ <- Files[IO].delete(guides / "old.md")
      _ <- Main.run(config)
      _ <- assertIO(Files[IO].exists(docs / "docs" / "old.md"), false)
    yield ()

  test("a separate source can contain the same text as an existing destination"):
    val project = tmpDir()
    val config = Config(cli.CommandLineArgs(path = project.toNioPath))
    val docs = project / "docs"
    for
      _ <- write(project / "workspace.dsl", "workspace {\n !docs home.md\n}")
      _ <- write(project / "mkdocs.tmpl.yml", "site_name: Test")
      _ <- write(project / "home.md", "# Home")
      _ <- Files[IO].createDirectory(docs)
      _ <- write(docs / "index.md", "# Home")
      _ <- Main.run(config)
      _ <- assertIO(Files[IO].readUtf8(project / "home.md").compile.string, "# Home")
      _ <- assertIO(Files[IO].readUtf8(docs / "index.md").compile.string.map(_.startsWith("# Home\n")), true)
    yield ()

  test("publish and retire pages in a writable output with a read-only parent"):
    val project = tmpDir()
    val mounts = project / "mounts"
    val docs = mounts / "docs"
    val mkdocs = MkDocs(PathConfig(project.toNioPath, docs.toNioPath), Clock[IO])
    val page = Section(None, "# Published", "published.md")
    for
      _ <- Files[IO].createDirectories(docs)
      _ <- withPermissions(mounts, PosixPermissions(OwnerRead, OwnerExecute)) {
        for
          writable <- Files[IO].isWritable(mounts)
          _        <- IO(assume(!writable, "The test needs a user subject to directory permissions"))
          _        <- mkdocs.publishSite(Seq(page))(IO.unit)
          _        <- assertIO(Files[IO].isRegularFile(docs / page.filename), true)
          _        <- mkdocs.publishSite(Seq.empty)(IO.unit)
          _        <- assertIO(Files[IO].exists(docs / page.filename), false)
        yield ()
      }
    yield ()

  test("write MkDocs config"):
    val basePath = tmpDir()
    val docsDir = basePath / "mkdocs"
    val conf = PathConfig(basePath.toNioPath, docsDir.toNioPath)

    val ymlTemplate =
      """site_name: Test
        |repo_url: https://github.com/test/test
        |edit_uri: edit/main/
        |plugins:
        |  - techdocs-core
        |  - inline-select-svg
        |theme:
        |  name: material
        |  features:
        |    - content.tabs.link""".stripMargin

    val expected =
      s"""site_name: Test
          |repo_url: https://github.com/test/test
          |edit_uri: edit/main/
          |plugins:
          |- techdocs-core
          |- inline-select-svg
          |theme:
          |  name: material
          |  features:
          |  - content.tabs.link
          |docs_dir: ${conf.relativeDocsPath.toString}
          |nav:
          |- Section Group:
          |  - Title: index.md
          |""".stripMargin

    val sections = SectionGroup(
      Some("Section Group"),
      Seq(Section(Some("Title"), "# Title\n\nContent", "index.md"))
    )

    // write ymlTemplate to a file
    val writeYmlTemplate = Stream
      .emit(ymlTemplate)
      .through(fs2.text.utf8.encode)
      .through(Files[IO].writeAll(basePath / "mkdocs.tmpl.yml"))
      .compile
      .drain

    val prog = MkDocs(conf, Clock[IO])
      .writeMkDocsConfig(Stream.emit(sections))

    writeYmlTemplate *>
      prog *>
      assertIO(Files[IO].readUtf8(basePath / "mkdocs.yml").compile.string, expected)
