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

import com.structurizr.documentation.Decision
import com.structurizr.documentation.Documentation
import com.structurizr.documentation.Format
import com.vladsch.flexmark.ast.Image
import com.vladsch.flexmark.ast.ImageRef
import com.vladsch.flexmark.ast.LinkNodeBase
import com.vladsch.flexmark.parser.Parser
import com.vladsch.flexmark.util.ast.Document
import com.vladsch.flexmark.util.ast.Node
import com.vladsch.flexmark.util.sequence.BasedSequence

import java.nio.charset.StandardCharsets
import java.time.ZoneId
import java.util.HexFormat
import scala.jdk.CollectionConverters.*

import markdown.escape
import markdown.imgTabs

private[mkdocs] object Adrs:
  final case class Attachment(path: String, base64: String)
  private final case class Edit(span: BasedSequence, replacement: String, image: Option[Attachment] = None)
  private final case class Rendered(section: Section, images: List[Attachment], warnings: List[String])

  private lazy val parser: Parser =
    val builder: Parser.Builder = Parser.builder()
    val _ = builder.set(Parser.SPACE_IN_LINK_URLS, true)
    builder.build()

  private val scheme = """^[a-zA-Z][a-zA-Z0-9+.-]*:""".r

  private def isRelativeImage(url: String): Boolean =
    url.nonEmpty && !url.startsWith("/") && !url.startsWith("#") && !url.startsWith("?") &&
      scheme.findPrefixOf(url).isEmpty

  // Built-in importers use numbers. Custom importers can supply arbitrary IDs,
  // so encode unsafe ones without collapsing different IDs onto the same file.
  private def fileId(id: String): String =
    if id.matches("[a-zA-Z0-9_-]+") then id
    else "~" + HexFormat.of().formatHex(id.getBytes(StandardCharsets.UTF_8))

  private def order(decision: Decision): (Boolean, BigInt, String) =
    val id: String = decision.getId()
    val numeric = id.matches("[0-9]+")
    (!numeric, if numeric then BigInt(id) else BigInt(0), id)

private[mkdocs] final class Adrs(name: String, documentation: Documentation):
  import Adrs.*

  private val slug = SoftwareSystems.normaliseName(name)
  private val (supported: List[Decision], unsupported: List[Decision]) =
    documentation.getDecisions().asScala.toList.partition(_.getFormat() == Format.Markdown)
  private val decisions: List[Decision] = supported.sortBy(order)
  private val filenames: Map[String, String] = decisions.map { d =>
    d.getId() -> s"$slug-adr-${fileId(d.getId())}.md"
  }.toMap

  private lazy val attachments: Map[String, Attachment] = documentation
    .getImages()
    .asScala
    .iterator
    .map { image =>
      val path: String = image.getName()
      path -> Attachment(s"adrs/$slug/$path", image.getContent())
    }
    .toMap

  private def overview: Section =
    val header = """# Architecture decision records
                   |
                   || ID | Decision | Status | Date |
                   || --- | --- | --- | --- |""".stripMargin
    // Python Markdown does not recognise a backslash escape before '<'.
    def cell(text: String): String =
      escape(text.replaceAll("\\R", " ").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
    val rows: List[String] = decisions.map { d =>
      val id: String = d.getId()
      val link = s"[${cell(d.getTitle())}](${filenames(id)})"
      // Structurizr parses a calendar date at midnight in the JVM's local time zone.
      val date: String = Option(d.getDate()).fold("")(_.toInstant.atZone(ZoneId.systemDefault()).toLocalDate.toString)
      s"| ${cell(id)} | $link | ${cell(d.getStatus())} | $date |"
    }
    Section(Some("Overview"), (header :: rows).mkString("\n"), s"software-systems/$slug-adrs.md")

  // Structurizr replaces links to other ADR files with #<id> (or ./#<id>).
  // Only resolve known IDs within this system, leaving normal heading links alone.
  private def rewriteUrl(link: LinkNodeBase): Option[Edit] =
    val url: BasedSequence = link.getUrl()
    (link, url.toString.stripPrefix("./")) match
      case (_: Image, s"#${_}") => None
      case (_, s"#$ref")        =>
        val (id: String, anchor: String) = ref.span(_ != '#')
        filenames.get(id).map(filename => Edit(url, filename + anchor))
      case (_, path) =>
        attachments.get(path).map(image => Edit(url, s"../img/${image.path}", Some(image)))

  private def render(d: Decision): Rendered =
    val content: String = d.getContent()
    val document: Document = parser.parse(content)
    val nodes: Iterable[Node] = document.getDescendants().asScala
    // Replace a diagram at each image use, leaving shared reference definitions intact.
    val targets: List[(BasedSequence, String)] = nodes.iterator.collect {
      case image: Image                     => image.getChars() -> image.getUrl().toString
      case ref: ImageRef if ref.isDefined() => ref.getChars() -> ref.getReferenceNode(document).getUrl().toString
    }.toList
    val diagrams: List[Edit] = targets.collect {
      case (span, s"embed:$key") if key.matches("[a-zA-Z0-9_-]+") => Edit(span, imgTabs(key))
    }
    val missing: List[String] = targets.collect {
      case (_, path) if isRelativeImage(path) && !attachments.contains(path.stripPrefix("./")) =>
        s"Warning: Structurizr did not import image '$path' for ADR ${d.getId()} of '$name'."
    }.distinct
    val edits: List[Edit] = diagrams ++ nodes.iterator
      .collect { case link: LinkNodeBase => link }
      .flatMap(rewriteUrl)

    // Edit just the original source ranges, from the end so offsets remain valid.
    // Re-serialising Markdown would lose MkDocs extensions and author formatting.
    val body: StringBuilder = edits.sortBy(edit => -edit.span.getStartOffset()).foldLeft(new StringBuilder(content)) {
      case (md, Edit(span, value, _)) => md.replace(span.getStartOffset(), span.getEndOffset(), value)
    }
    val title = s"${d.getId()}. ${d.getTitle()}"
    val page = Section(Some(title), body.result(), s"software-systems/${filenames(d.getId())}")
    Rendered(page, edits.flatMap(_.image), missing)

  private val rendered: List[Rendered] = decisions.map(render)
  val warnings: List[String] = unsupported.map { d =>
    s"Warning: skipping ADR ${d.getId()} for '$name'. Only Markdown is supported, found ${d.getFormat()}."
  } ++ rendered.flatMap(_.warnings)
  val images: List[Attachment] = rendered.flatMap(_.images).distinctBy(_.path)
  val sectionGroup: Option[SectionGroup] =
    Option.when(rendered.nonEmpty)(SectionGroup(Some("ADRs"), overview :: rendered.map(_.section)))
