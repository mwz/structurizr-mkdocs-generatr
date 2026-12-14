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
import com.structurizr.documentation.Image
import munit.FunSuite

import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

object AdrsTest:
  def decision(id: String, title: String, content: String): Decision =
    val d = Decision(id)
    d.setTitle(title)
    d.setFormat(Format.Markdown)
    d.setStatus("Accepted")
    d.setContent(content)
    d

class AdrsTest extends FunSuite:
  import AdrsTest.decision

  private def render(decisions: Decision*): Adrs =
    val docs = Documentation()
    decisions.foreach(docs.addDecision)
    Adrs("Parcel Collection", docs)

  private def pages(adrs: Adrs): Seq[Section] =
    adrs.sectionGroup match
      case Some(SectionGroup(Some("ADRs"), sections)) => sections.collect { case s: Section => s }
      case other                                      => fail(s"Expected an ADR group, got $other")

  test("omit empty groups and warn about unsupported decisions"):
    assertEquals(render().sectionGroup, None)
    val unsupported = decision("1", "Store", "= Store")
    unsupported.setFormat(Format.AsciiDoc)
    val adrs: Adrs = render(unsupported)
    assertEquals(adrs.sectionGroup, None)
    assertEquals(
      adrs.warnings,
      List("Warning: skipping ADR 1 for 'Parcel Collection'. Only Markdown is supported, found AsciiDoc.")
    )
    assertEquals(
      pages(render(unsupported, decision("2", "Retry", "# Retry"))).map(_.title),
      Seq(Some("Overview"), Some("2. Retry"))
    )

  test("render a decision log with escaped metadata and preserve the original Markdown"):
    val content = "# 1. Save [a|b]\n\n## Status\n\nAccepted\n\n## Context\n\nA | B\n"
    val d = decision("1", "Save [a|b]", content)
    d.setStatus("Accepted | revised")
    d.setDate(Date.from(LocalDate.of(2026, 7, 14).atStartOfDay(ZoneId.systemDefault()).toInstant))
    val overview =
      """# Architecture decision records
        |
        || ID | Decision | Status | Date |
        || --- | --- | --- | --- |
        || 1 | [Save \[a\|b\]](parcel-collection-adr-1.md) | Accepted \| revised | 2026-07-14 |""".stripMargin
    assertEquals(
      pages(render(d)),
      Seq(
        Section(Some("Overview"), overview, "software-systems/parcel-collection-adrs.md"),
        Section(Some("1. Save [a|b]"), content, "software-systems/parcel-collection-adr-1.md")
      )
    )

  test("escape literal HTML and entities in overview cells without changing the decision"):
    val title = "Accept <event> and [a|b] or A & B &lt;"
    val d = decision("1", title, s"# $title")
    d.setStatus("Review <draft>")
    val sections: Seq[Section] = pages(render(d))
    val row =
      """| 1 | [Accept &lt;event&gt; and \[a\|b\] or A &amp; B &amp;lt;](parcel-collection-adr-1.md) | Review &lt;draft&gt; |  |"""
    assertEquals(sections.head.md.linesIterator.toList.last, row)
    assertEquals(sections.last.title, Some(s"1. $title"))
    assertEquals(sections.last.md, s"# $title")

  test("sort numeric IDs before custom IDs, keep filenames stable and confine them to one directory"):
    val ids = List("z", "10", "1", "a", "2", "../outside")
    val ordered: Seq[Section] = pages(render(ids.map(id => decision(id, "Same", "# Same"))*))
    assertEquals(ordered.tail.map(_.title), Seq("1", "2", "10", "../outside", "a", "z").map(id => Some(s"$id. Same")))
    assert(ordered.head.md.contains("| 2 | [Same](parcel-collection-adr-2.md) | Accepted |  |"))
    assert(ordered.forall(_.filename.matches("software-systems/parcel-collection-adr[^/]+.md")))
    assertEquals(ordered.map(_.filename).distinct.size, ordered.size)
    assertEquals(pages(render(decision("1", "Renamed", "# Renamed"))).last.filename, ordered(1).filename)

  test("resolve Structurizr decision links and embedded diagrams without modifying examples or other anchors"):
    val unchanged =
      """[Context](#context) [Missing](#3) [External](https://example.org/#2)
        |
        |`[code](#2)` and `![](embed:Sample)`
        |
        |~~~markdown
        |[example](#2)
        |![](embed:Sample)
        |~~~
        |
        |    [indented](#2)
        |""".stripMargin
    val content =
      """# First
        |
        |Superseded by [second](#2). See [details](./#2#context "Context").
        |
        |[Reference][second]
        |
        |[second]: #2
        |
        |![Retry](embed:RepeatDeposit)
        |
        |""".stripMargin + unchanged
    val rendered: Seq[Section] = pages(render(decision("1", "First", content), decision("2", "Second", "# Second")))
    val expected = content
      .replace("[second](#2)", "[second](parcel-collection-adr-2.md)")
      .replace("./#2#context", "parcel-collection-adr-2.md#context")
      .replace("[second]: #2", "[second]: parcel-collection-adr-2.md")
      .replace("![Retry](embed:RepeatDeposit)", markdown.imgTabs("RepeatDeposit"))
    assertEquals(rendered(1).md, expected)

  test("use the parsed destination for titled and reference-style diagram images only"):
    val content =
      """![Retry](embed:Retry-Deposit_2 "Sequence")
        |
        |![Repeat][diagram]
        |
        |[diagram]: embed:Retry-Deposit_2
        |
        |[link](embed:Retry-Deposit_2) ![invalid](embed:../outside) ![empty](embed:)
        |
        |`![code](embed:Retry-Deposit_2)`""".stripMargin
    val adrs: Adrs = render(decision("1", "Retry", content))
    val tabs = markdown.imgTabs("Retry-Deposit_2")
    val expected = content
      .replace("""![Retry](embed:Retry-Deposit_2 "Sequence")""", tabs)
      .replace("![Repeat][diagram]", tabs)
    assertEquals(pages(adrs).last.md, expected)
    assertEquals(adrs.warnings, Nil)

  test("warn once per missing local image in a decision and leave the Markdown unchanged"):
    val content =
      """![Missing](figures/a.svg "Caption") ![Again](figures/a.svg)
        |
        |![Other][fig]
        |
        |[fig]: figures/b.png
        |
        |[File](notes.md) ![Fragment](#2) ![Remote](https://example.org/a.svg)
        |![Data](data:image/png;base64,AQID) ![CDN](//example.org/b.png) ![Site](/img/c.svg)
        |
        |`![Example](ignored.png)`""".stripMargin
    val adrs: Adrs = render(decision("1", "Display", content))
    assertEquals(
      adrs.warnings,
      List(
        "Warning: Structurizr did not import image 'figures/a.svg' for ADR 1 of 'Parcel Collection'.",
        "Warning: Structurizr did not import image 'figures/b.png' for ADR 1 of 'Parcel Collection'."
      )
    )
    assertEquals(adrs.images, Nil)
    assertEquals(pages(adrs).last.md, content)

  test("export only referenced system images and preserve their relative paths"):
    val docs = Documentation()
    docs.addImage(Image("figures/display.png", "image/png", "AQID"))
    docs.addImage(Image("unrelated.png", "image/png", "BAUG"))
    val content = "![display](figures/display.png)\n\n![again](./figures/display.png)\n\n`![](unrelated.png)`"
    docs.addDecision(decision("1", "Display", content))
    val adrs = Adrs("Locker Control", docs)
    val path = "adrs/locker-control/figures/display.png"
    assertEquals(adrs.warnings, Nil)
    assertEquals(adrs.images, List(Adrs.Attachment(path, "AQID")))
    assertEquals(
      pages(adrs).last.md,
      s"![display](../img/$path)\n\n![again](../img/$path)\n\n`![](unrelated.png)`"
    )
