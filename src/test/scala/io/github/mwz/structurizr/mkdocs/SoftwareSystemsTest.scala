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

import com.structurizr.Workspace as SWorkspace
import com.structurizr.documentation.Image
import com.structurizr.model.Component
import com.structurizr.model.Container
import com.structurizr.model.SoftwareSystem
import com.structurizr.view.ViewSet
import munit.FunSuite

import scala.collection.immutable.TreeMap

case class TestSystem(name: String, group: String = "", containers: List[TestContainer] = List.empty)
case class TestContainer(name: String)

def createWorkspace(systems: List[TestSystem]): (SWorkspace, List[SoftwareSystem]) =
  val workspace = new SWorkspace("test", "")
  workspace.getModel().addProperty("structurizr.groupSeparator", "/")
  val sys = systems.map { system =>
    val sys = workspace.getModel().addSoftwareSystem(system.name, "")
    sys.setGroup(system.group)
    system.containers.foreach(container => sys.addContainer(container.name))
    sys
  }
  (workspace, sys)

class SoftwareSystemsTest extends FunSuite:
  test("return systems with groups"):
    val (_, systems @ List(system1, system2, system3, system4)) =
      createWorkspace(
        List(
          TestSystem("system1", "group1"),
          TestSystem("system2"),
          TestSystem("system3", "group1/group2"),
          TestSystem("system4", "group3")
        )
      )
    assertEquals(
      SoftwareSystems(systems, null, Set(), "/").allSystems(),
      List(
        System(List("group1"), system1),
        System(List.empty, system2),
        System(List("group1", "group2"), system3),
        System(List("group3"), system4)
      )
    )

  test("create simple system tree"):
    val (_, systems @ List(system1, system2, system3, system4)) =
      createWorkspace(
        List(
          TestSystem("system1", "group1"),
          TestSystem("system2"),
          TestSystem("system3", "group2"),
          TestSystem("system4", "group3")
        )
      )
    assertEquals(
      SoftwareSystems(systems, null, Set(), "/").tree(),
      TreeMap(
        "group1" -> Group(
          "group1",
          TreeMap(
            "system1" -> System(List("group1"), system1)
          )
        ),
        "system2" -> System(List.empty, system2),
        "group2" -> Group(
          "group2",
          TreeMap(
            "system3" -> System(List("group2"), system3)
          )
        ),
        "group3" -> Group(
          "group3",
          TreeMap(
            "system4" -> System(List("group3"), system4)
          )
        )
      )
    )

  test("create nested system tree"):
    val (_, systems @ List(system1, system2, system3, system4)) =
      createWorkspace(
        List(
          TestSystem("system1", "group1"),
          TestSystem("system2"),
          TestSystem("system3", "group1/group2"),
          TestSystem("system4", "group3")
        )
      )
    assertEquals(
      SoftwareSystems(systems, null, Set(), "/").tree(),
      TreeMap(
        "group1" -> Group(
          "group1",
          TreeMap(
            "system1" -> System(List("group1"), system1),
            "group2" -> Group(
              "group2",
              TreeMap(
                "system3" -> System(List("group1", "group2"), system3)
              )
            )
          )
        ),
        "system2" -> System(List.empty, system2),
        "group3" -> Group(
          "group3",
          TreeMap(
            "system4" -> System(List("group3"), system4)
          )
        )
      )
    )

  test("group wins when a group name clashes with a system name"):
    // When an ungrouped system and a group share a name at the same level, they
    // collide on the same TreeMap key. buildTree resolves this deterministically:
    // the group wins (right operand of `++`), so the colliding ungrouped system
    // is dropped.
    val (_, systems @ List(dropped, child)) =
      createWorkspace(
        List(
          TestSystem("clash"),
          TestSystem("child", "clash")
        )
      )
    dropped.getDocumentation().addDecision(AdrsTest.decision("1", "Hidden", "![Hidden](hidden.png)"))
    dropped.getDocumentation().addImage(Image("hidden.png", "image/png", "AQID"))
    val softwareSystems = SoftwareSystems(systems, null, Set(), "/")
    assertEquals(
      softwareSystems.tree(),
      TreeMap(
        "clash" -> Group(
          "clash",
          TreeMap(
            "child" -> System(List("clash"), child)
          )
        )
      )
    )
    // the dropped software system is surfaced for logging
    assertEquals(softwareSystems.nameClashes(), Set("clash"))
    assertEquals(softwareSystems.adrs.flatMap(_.images), Seq.empty)

  test("pretty print"):
    val (workspace, systems) =
      createWorkspace(
        List(
          TestSystem("system1", "group1"),
          TestSystem("system2"),
          TestSystem("system3", "group1/group1.1"),
          TestSystem("system4", "group2"),
          TestSystem("system5", "group1/group1.1/group1.2")
        )
      )

    assertEquals(
      SoftwareSystems(systems, workspace.getViews(), Set(), "/").prettyPrint(),
      """
      |- group1
      |  - group1.1
      |    - group1.2
      |      - system5
      |    - system3
      |  - system1
      |- group2
      |  - system4
      |- system2""".stripMargin
    )

  test("create the summary view"):
    val (workspace, systems) =
      createWorkspace(
        List(
          TestSystem("system1", "group1"),
          TestSystem("system2"),
          TestSystem("system3", "group1/group1.1"),
          TestSystem("system4", "group2"),
          TestSystem("system5", "group1/group1.1/group1.2")
        )
      )
    assertEquals(
      SoftwareSystems(systems, workspace.getViews(), Set(), "/").summaryView(),
      """# Software Systems
        |
        |## group1
        |- group1.1
        |  - group1.2
        |    - [system5](system5)
        |  - [system3](system3)
        |- [system1](system1)
        |## group2
        |- [system4](system4)
        |## Others
        |- [system2](system2)
        |""".stripMargin.stripSuffix("\n")
    )

  test("omit the Others heading when every system belongs to a group"):
    val (workspace, systems) = createWorkspace(List(TestSystem("billing", "Finance")))
    assertEquals(
      SoftwareSystems(systems, workspace.getViews(), Set(), "/").summaryView(),
      "# Software Systems\n\n## Finance\n- [billing](billing)"
    )

  test("create basic section hierarchy"):
    val (workspace, systems) =
      createWorkspace(
        List(
          TestSystem("system1", "group1"),
          TestSystem("system2"),
          TestSystem("system3", "group1/group2"),
          TestSystem("system4", "group3")
        )
      )
    assertEquals(
      SoftwareSystems(systems, workspace.getViews(), Set(), "/").sectionHierarchy(),
      SectionGroup(
        Some("Software Systems"),
        List(
          SectionGroup(
            Some("group1"),
            List(
              SectionGroup(Some("group2"), List(Section(Some("system3"), "", "software-systems/system3.md"))),
              Section(Some("system1"), "", "software-systems/system1.md")
            )
          ),
          SectionGroup(Some("group3"), List(Section(Some("system4"), "", "software-systems/system4.md"))),
          Section(Some("system2"), "", "software-systems/system2.md")
        )
      )
    )

  test("scope ADRs to each software system and place them after About even without any views"):
    val workspace = new SWorkspace("Parcels", "")
    val collection = workspace.getModel().addSoftwareSystem("Collection")
    val locker = workspace.getModel().addSoftwareSystem("Locker")
    val carrier = workspace.getModel().addSoftwareSystem("Carrier")
    workspace.getDocumentation().addDecision(AdrsTest.decision("1", "Global", "# Global"))
    carrier.addContainer("API").getDocumentation().addDecision(AdrsTest.decision("1", "API", "# API"))
    collection.getDocumentation().addDecision(AdrsTest.decision("1", "Queue", "# Queue"))
    locker.getDocumentation().addDecision(AdrsTest.decision("1", "Retry", "# Retry"))
    val views: ViewSet = workspace.getViews()
    val _ = views.createSystemContextView(collection, "CollectionContext")
    val hierarchy: SectionHierarchy =
      SoftwareSystems(Seq(locker, carrier, collection), views, Set.empty, "/").sectionHierarchy()

    hierarchy match
      case SectionGroup(
            _,
            Seq(
              Section(Some("Carrier"), "", _),
              SectionGroup(
                Some("Collection"),
                Seq(
                  Section(Some("About"), _, _),
                  SectionGroup(Some("ADRs"), collectionPages),
                  Section(Some("Context views"), _, _)
                )
              ),
              SectionGroup(Some("Locker"), Seq(Section(Some("About"), _, _), SectionGroup(Some("ADRs"), lockerPages)))
            )
          ) =>
        assertEquals(collectionPages.last, Section(Some("1. Queue"), "# Queue", "software-systems/collection-adr-1.md"))
        assertEquals(lockerPages.last, Section(Some("1. Retry"), "# Retry", "software-systems/locker-adr-1.md"))
      case other => fail(s"Unexpected system hierarchy: $other")

  test("render declared component views before attached images on the same page"):
    val workspace = new SWorkspace("Parcels", "")
    val collection = workspace.getModel().addSoftwareSystem("Collection")
    val api = collection.addContainer("API")
    val views = workspace.getViews()
    val image = views.createImageView(api, "ApiOverview")
    image.setContent("https://example.org/overview.svg")
    val _ = views.createComponentView(api, "CollectionComponents")

    val hierarchy = SoftwareSystems(Seq(collection), views, Set.empty, "/").sectionHierarchy()
    val componentPages = hierarchy match
      case SectionGroup(_, Seq(SectionGroup(_, pages))) =>
        pages.collect { case Section(Some("Component views"), md, _) => md }
      case other => fail(s"Expected a single software system in the hierarchy, got $other")
    assertEquals(componentPages, Seq(markdown.imgTabs("CollectionComponents") + markdown.imageView(image)))

  test("test elements of a given type are members of a Software System"):
    val (_, List(system1, system2, system3, _)) =
      createWorkspace(
        List(
          TestSystem("system1", "group1", List(TestContainer("container1"))),
          TestSystem("system2"),
          TestSystem("system3", "group2", List(TestContainer("container2"), TestContainer("container3"))),
          TestSystem("system4", "group3")
        )
      )
    val c1 = system1.getContainerWithName("container1")
    val c2 = system3.getContainerWithName("container2")
    val c3 = system3.getContainerWithName("container3")

    assert(SoftwareSystems.isSystemMemberOfType[SoftwareSystem](using system1)(system1))
    assert(SoftwareSystems.isSystemMemberOfType[Container](using system1)(c1))
    assert(!SoftwareSystems.isSystemMemberOfType[Component](using system1)(c1))
    assert(!SoftwareSystems.isSystemMemberOfType[Container](using system1)(c2))
    assert(!SoftwareSystems.isSystemMemberOfType[SoftwareSystem](using system1)(system2))
    assert(SoftwareSystems.isSystemMemberOfType[Container](using system3)(c3))
