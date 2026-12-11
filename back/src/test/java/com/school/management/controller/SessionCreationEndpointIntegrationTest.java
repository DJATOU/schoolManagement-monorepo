package com.school.management.controller;

import com.jayway.jsonpath.JsonPath;
import com.school.management.persistance.GroupEntity;
import com.school.management.persistance.PricingEntity;
import com.school.management.persistance.RoomEntity;
import com.school.management.persistance.SchoolYearEntity;
import com.school.management.persistance.SessionSeriesEntity;
import com.school.management.persistance.TeacherEntity;
import com.school.management.repository.RoomRepository;
import com.school.management.repository.TeacherRepository;
import com.school.management.service.correction.CorrectionIntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Création d'une séance à l'unité par {@code POST /api/sessions}, telle que l'écran
 * « Nouvelle séance » l'envoie : la requête ne désigne aucune série.
 *
 * <p>Le serveur est seul décideur de la série : il rattache la séance à la série en cours du
 * groupe, ou en ouvre une nouvelle quand le groupe n'en a pas ou que la série en cours est
 * pleine, nommée d'après la date de la séance ({@code "{groupe} - MM-yyyy-NNN"}). Exiger un
 * identifiant de série obligeait le navigateur à créer la série lui-même, requête que le serveur
 * refusait (« Name is required ») : la séance n'était jamais créée.</p>
 */
@AutoConfigureMockMvc
@DisplayName("Création d'une séance à l'unité : la série est choisie par le serveur")
class SessionCreationEndpointIntegrationTest extends CorrectionIntegrationTestSupport {

    @Autowired private MockMvc mockMvc;
    @Autowired private TeacherRepository teacherRepository;
    @Autowired private RoomRepository roomRepository;

    private TeacherEntity teacher;
    private RoomEntity room;

    @BeforeEach
    void setUpTeacherAndRoom() {
        teacher = teacherRepository.save(TeacherEntity.builder().firstName("Karim").lastName("Haddad").build());
        room = roomRepository.save(RoomEntity.builder().name("Salle 1").capacity(20).build());
    }

    @Test
    @DisplayName("groupe sans série : la séance est créée et ouvre la série « … - 03-2030-001 »")
    void firstSessionOfAGroupOpensItsFirstSeries() throws Exception {
        GroupEntity math = newGroup("Math 3AS", year);

        create(math, "2030-03-04")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionSeriesId").isNotEmpty())
                .andExpect(jsonPath("$.seriesName").value("Math 3AS - 03-2030-001"));

        List<SessionSeriesEntity> series = seriesRepository.findByGroupId(math.getId());
        assertThat(series).hasSize(1);
        assertThat(series.get(0).getName()).isEqualTo("Math 3AS - 03-2030-001");
        assertThat(series.get(0).getTotalSessions()).isEqualTo(2);
        assertThat(sessionRepository.countBySessionSeriesId(series.get(0).getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("série en cours pleine : une nouvelle série est ouverte, la série pleine reste à 2 séances")
    void fullCurrentSeriesOpensANewOne() throws Exception {
        MvcResult result = create(group, "2030-03-04")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seriesName").value("Math 1ère A - 03-2030-001"))
                .andReturn();

        Long seriesId = seriesIdOf(result);
        assertThat(seriesId).isNotIn(s1.getId(), s2.getId());
        SessionSeriesEntity opened = seriesRepository.findById(seriesId).orElseThrow();
        assertThat(opened.getName()).isEqualTo("Math 1ère A - 03-2030-001");
        assertThat(opened.getTotalSessions()).isEqualTo(2);
        assertThat(sessionRepository.countBySessionSeriesId(s2.getId())).isEqualTo(2);
        assertThat(seriesRepository.findByGroupId(group.getId())).hasSize(3);
    }

    @Test
    @DisplayName("série en cours non pleine : la séance la rejoint, la suivante ouvre « … - 03-2030-002 »")
    void sessionJoinsTheCurrentSeriesUntilItIsFull() throws Exception {
        GroupEntity math = newGroup("Math 3AS", year);

        Long first = seriesIdOf(create(math, "2030-03-02")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seriesName").value("Math 3AS - 03-2030-001"))
                .andReturn());
        Long second = seriesIdOf(create(math, "2030-03-09")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seriesName").value("Math 3AS - 03-2030-001"))
                .andReturn());
        Long third = seriesIdOf(create(math, "2030-03-16")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seriesName").value("Math 3AS - 03-2030-002"))
                .andReturn());

        assertThat(second).isEqualTo(first);
        assertThat(third).isNotEqualTo(first);
        assertThat(seriesRepository.findByGroupId(math.getId())).hasSize(2);
        assertThat(sessionRepository.countBySessionSeriesId(first)).isEqualTo(2);
        assertThat(sessionRepository.countBySessionSeriesId(third)).isEqualTo(1);
    }

    @Test
    @DisplayName("année scolaire close : création refusée (409), ni séance ni série écrite")
    void closedSchoolYearRefusesTheSession() throws Exception {
        SchoolYearEntity closed = schoolYearRepository.save(SchoolYearEntity.builder()
                .label("2028-2029").startDate(date(2028, 9, 1)).endDate(date(2029, 6, 30))
                .isCurrent(false).build());
        GroupEntity old = newGroup("Math 3AS 2028", closed);

        create(old, "2029-03-04").andExpect(status().isConflict());

        assertThat(seriesRepository.findByGroupId(old.getId())).isEmpty();
        assertThat(sessionRepository.findAll())
                .noneMatch(session -> session.getGroup() != null
                        && session.getGroup().getId().equals(old.getId()));
    }

    private GroupEntity newGroup(String name, SchoolYearEntity schoolYear) {
        PricingEntity pricing = pricingRepository.save(PricingEntity.builder().price(PRICE).build());
        return groupRepository.save(GroupEntity.builder()
                .name(name).price(pricing).schoolYear(schoolYear).sessionNumberPerSerie(2).build());
    }

    /**
     * Le corps que {@code SessionFormComponent.prepareSubmissionData()} envoie : sans
     * {@code sessionSeriesId}, de 10 h à 12 h (UTC) le jour donné.
     */
    private ResultActions create(GroupEntity target, String day) throws Exception {
        String json = "{\"title\":\"Séance du " + day + "\",\"description\":\"\",\"sessionType\":\"COURS\""
                + ",\"sessionDateStart\":\"" + day + "T00:00:00.000Z\""
                + ",\"sessionDateEnd\":\"" + day + "T00:00:00.000Z\""
                + ",\"sessionTimeStart\":\"" + day + "T10:00:00.000Z\""
                + ",\"sessionTimeEnd\":\"" + day + "T12:00:00.000Z\""
                + ",\"groupId\":" + target.getId()
                + ",\"roomId\":" + room.getId()
                + ",\"teacherId\":" + teacher.getId() + "}";
        return mockMvc.perform(post("/api/sessions")
                .with(user("directrice").roles("ADMIN"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private static Long seriesIdOf(MvcResult result) throws Exception {
        Number id = JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.sessionSeriesId");
        return id.longValue();
    }
}
