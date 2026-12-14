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
import fs2.Stream
import fs2.io.file.Files
import munit.CatsEffectSuite

import java.nio.file.Path
import scala.jdk.CollectionConverters.*

class WorkspaceTest extends CatsEffectSuite:
  test("fail to read non-existing workspace file"):
    val config = PathConfig(Path.of("non-existing-path"), Path.of("non-existing-path/docs"))
    interceptIO[Exception](Workspace(config).get())

  test("read the example workspace"):
    val conf = PathConfig(Path.of("example"), Path.of("example/workspace-docs"))
    val workspace = Workspace(conf).get()

    val expectedSystems = Set(
      "Carrier Tracking",
      "Locker Control",
      "Parcel Collection",
      "SMS Provider"
    )

    val systems = workspace.map(_.getModel().getSoftwareSystems().asScala.toSet.map(_.getName()))
    assertIO(systems, expectedSystems)

  test("report ADR images skipped by the Structurizr importer even when the file exists"):
    val dsl =
      """workspace {
        |    model {
        |        softwareSystem "Store" {
        |            !adrs decisions
        |        }
        |    }
        |}""".stripMargin
    // A plain reference to the same file would cause Structurizr to import it for both spellings.
    val decision =
      """# 1. Display
        |
        |![Plain](figures/plain.svg)
        |
        |![Relative](./figures/relative.svg)""".stripMargin
    val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"></svg>"""
    Files[IO].tempDirectory.use { root =>
      def write(path: String, content: String): IO[Unit] =
        Stream.emit(content).through(Files[IO].writeUtf8(root / path)).compile.drain

      val conf = PathConfig(root.toNioPath, (root / "docs").toNioPath)
      for
        _         <- Files[IO].createDirectories(root / "decisions/figures")
        _         <- write("workspace.dsl", dsl)
        _         <- write("decisions/0001-display.md", decision)
        _         <- write("decisions/figures/plain.svg", svg)
        _         <- write("decisions/figures/relative.svg", svg)
        workspace <- Workspace(conf).get()
      yield
        val system = workspace.getModel().getSoftwareSystemWithName("Store")
        val adrs = Adrs(system.getName(), system.getDocumentation())
        assertEquals(adrs.images.map(_.path), List("adrs/store/figures/plain.svg"))
        assertEquals(
          adrs.warnings,
          List("Warning: Structurizr did not import image './figures/relative.svg' for ADR 1 of 'Store'.")
        )
    }
