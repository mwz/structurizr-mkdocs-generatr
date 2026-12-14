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
import com.structurizr.Workspace as SWorkspace
import com.structurizr.model.SoftwareSystem
import fs2.Stream
import fs2.io.file.Files
import fs2.io.file.Path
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

  test("reject an ADR filename that clashes with another system before writing pages or navigation"):
    val workspace = new SWorkspace("Parcels", "")
    val store = workspace.getModel().addSoftwareSystem("Store")
    store.getDocumentation().addDecision(AdrsTest.decision("1", "Save receipts", "# Save receipts"))
    val other = workspace.getModel().addSoftwareSystem("Store ADR 1")
    checkCollision(workspace, Seq(store, other), "store-adr-1.md")

  test("reject clashing system slugs before writing anything even without ADRs"):
    val workspace = new SWorkspace("Parcels", "")
    val collection = workspace.getModel().addSoftwareSystem("Parcel Collection")
    val other = workspace.getModel().addSoftwareSystem("Parcel-Collection")
    checkCollision(workspace, Seq(collection, other), "parcel-collection.md")

  private def checkCollision(workspace: SWorkspace, entries: Seq[SoftwareSystem], filename: String): IO[Unit] =
    val project: Path = tmpDir()
    val config = Config(cli.CommandLineArgs(path = project.toNioPath))
    val systems = SoftwareSystems(entries, workspace.getViews(), Set.empty, "/")
    val run: IO[Unit] = Main.exec(
      Docs(Seq.empty),
      systems,
      Assets(config.assets),
      Diagrams(workspace, config),
      MkDocs(config.path, Clock[IO]),
      PostProcess(config.path)
    )
    for
      error             <- interceptIO[IOException](run)
      paths: List[Path] <- Files[IO].list(project).compile.toList
    yield
      assertEquals(error.getMessage, s"Multiple sections generate the same page: software-systems/$filename")
      assertEquals(paths, Nil)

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
