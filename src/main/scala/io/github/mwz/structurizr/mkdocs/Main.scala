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

import caseapp.*
import caseapp.catseffect.*
import cats.effect.*
import fs2.Stream

import java.nio.file.Path
import scala.jdk.CollectionConverters.*

import cli.CommandLineArgs

object Main extends IOCaseApp[CommandLineArgs]:
  def run(options: CommandLineArgs, remainingArgs: RemainingArgs): IO[ExitCode] =
    run(Config(options)).as(ExitCode.Success)

  def run(config: Config): IO[Unit] = for
    workspace <- Workspace(config.path).get()
    docs = Docs(workspace.getDocumentation().getSections().asScala.toSeq)
    softwareSystems = SoftwareSystems(
      workspace.getModel().getSoftwareSystems().asScala.toSeq,
      workspace.getViews(),
      workspace.getModel().getRelationships().asScala.toSet,
      workspace.getModel().getProperties().asScala.getOrElse("structurizr.groupSeparator", "/")
    )
    images = Assets(config.assets, softwareSystems.adrs.flatMap(_.images))
    diagrams = Diagrams(workspace, config)
    postProcess = PostProcess(config.path)
    _ <- exec(docs, softwareSystems, images, diagrams, MkDocs(config.path, Clock[IO]), postProcess)
  yield ()

  def exec(
      docs: Docs,
      softwareSystems: SoftwareSystems,
      images: Assets,
      diagrams: Diagrams,
      mkDocs: MkDocs,
      postProcess: PostProcess
  ): IO[Unit] =
    val sections: Stream[IO, SectionHierarchy] =
      Stream.emits(docs.sections()) ++
        Stream.emit(softwareSystems.summarySection()) ++
        Stream.emit(softwareSystems.sectionHierarchy())
    // Warn when a software system is dropped because its name clashes
    // with a group of the same name at the same level.
    val warnNameClashes: IO[Unit] =
      softwareSystems.nameClashes().toList.sorted.foldLeft(IO.unit) { (log, name) =>
        log >> IO.println(
          s"Warning: software system '$name' has the same name as a group and is omitted from the navigation."
        )
      }
    val warnAdrs: IO[Unit] = Stream.emits(softwareSystems.adrs.flatMap(_.warnings)).evalMap(IO.println).compile.drain
    warnNameClashes >> warnAdrs >>
      MkDocs.checkFilenames(sections) >>
      (mkDocs.writeSectionHierarchy(sections) &> mkDocs.writeMkDocsConfig(sections)) >>
      // post-process the written config (e.g. copy extra_css files)
      postProcess.run() >>
      images.copy() >>
      // export diagrams at the end as this mutates the elements' url property
      diagrams.exportAll()
