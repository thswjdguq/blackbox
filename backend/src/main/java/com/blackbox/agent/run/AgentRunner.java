package com.blackbox.agent.run;

import com.blackbox.agent.AgentProperties;
import com.blackbox.agent.AgentProposal;
import com.blackbox.agent.AgentProposalRepository;
import com.blackbox.agent.AgentRun;
import com.blackbox.agent.AgentRunRepository;
import com.blackbox.agent.model.AgentModel;
import com.blackbox.agent.model.AgentModelException;
import com.blackbox.agent.model.PseudonymousModel;
import com.blackbox.service.ProjectPeopleNames;
import com.blackbox.service.Pseudonyms;
import com.blackbox.agent.proposal.ProposalKind;
import com.blackbox.agent.proposal.ProposalKinds;
import com.blackbox.agent.proposal.ProposalService;
import com.blackbox.agent.skill.AgentSkill;
import com.blackbox.agent.tool.AgentToolbox;
import com.blackbox.entity.Project;
import com.blackbox.entity.ProjectMember;
import com.blackbox.entity.User;
import com.blackbox.exception.ForbiddenException;
import com.blackbox.service.ProjectAccessChecker;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 실행 하나를 처음부터 끝까지 맡는다(K-30 2장·4장).
 * prepare는 스트림이 시작되기 전에 확인할 것을 보고 실행 기록을 만든다. 여기서 난 예외는 HTTP 오류가 된다.
 * execute는 모델을 부르고 결과를 알린다. 예외를 던지지 않고 done이나 error로 끝낸다.
 */
@Component
public class AgentRunner {
    private static final Logger log = LoggerFactory.getLogger(AgentRunner.class);
    public static final String FAILED = "AI 응답을 받지 못했습니다. 다시 시도해주세요";
    public static final String UNAVAILABLE = "AI 기능이 설정되지 않았습니다";

    private final Map<String, AgentSkill> skills;
    private final ProposalKinds kinds;
    private final AgentInstructions instructions;
    private final AgentToolbox toolbox;
    private final AgentModel model;
    private final AgentRunRepository runs;
    private final AgentProposalRepository proposals;
    private final ProjectAccessChecker access;
    private final AgentProperties properties;
    private final ObjectMapper json;
    private final ProjectPeopleNames people;

    public AgentRunner(List<AgentSkill> skills, ProposalKinds kinds, AgentInstructions instructions, AgentToolbox toolbox,
                       AgentModel model, AgentRunRepository runs, AgentProposalRepository proposals,
                       ProjectAccessChecker access, AgentProperties properties, ObjectMapper json, ProjectPeopleNames people) {
        // 이름이 겹치면 서버가 뜰 때 실패한다. 순서(@Order)는 화면에 보이는 순서다
        this.skills = skills.stream().collect(Collectors.toMap(AgentSkill::name, Function.identity(),
                (a, b) -> { throw new IllegalStateException("실행 종류의 이름이 겹칩니다: " + a.name()); }, LinkedHashMap::new));
        this.kinds = kinds; this.instructions = instructions; this.toolbox = toolbox; this.model = model;
        this.runs = runs; this.proposals = proposals; this.access = access; this.properties = properties; this.json = json; this.people = people;
    }

    public Collection<AgentSkill> skills() { return skills.values(); }

    /** contributor는 요청한 사람이 기록을 만들 수 있는 역할(팀장·팀원)인가다 */
    /** startedNanos는 시간 상한을 재는 기준이다(System.nanoTime). 기록에 남는 시작 시각(run.startedAt)과 따로 둔다 */
    public record Prepared(AgentRun run, AgentSkill skill, boolean contributor, JsonNode input, String material, long startedNanos) {}

    @Transactional
    public Prepared prepare(UUID projectId, User user, String skillName, JsonNode input) {
        Project project = access.getProject(projectId);
        ProjectMember member = access.requireMember(project, user);
        boolean contributor = ProjectAccessChecker.canContribute(member);
        AgentSkill skill = skills.get(skillName);
        if (skill == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "모르는 실행 종류입니다");
        if (!skill.allows(contributor)) throw new ForbiddenException(ProposalService.OBSERVER_REFUSED);
        // 보관된 프로젝트는 글로만 답하는 실행(물어보기·상태 요약)도 막는다. 새 실행 기록과 모델 사용량을 만드는 쓰기다(K-60 3장)
        access.requireNotArchived(project);
        JsonNode given = input == null ? json.createObjectNode() : input;
        String material = skill.material(projectId, user, given);
        if (!model.available()) {
            throw new AgentModelException(AgentModelException.Reason.UNAVAILABLE, UNAVAILABLE, null);
        }

        // 아래 두 확인과 실행 기록을 한 묶음으로 만든다. 동시에 들어온 요청도 하나씩 차례로 확인한다(K-30 6장의 409·429)
        runs.lockProject(projectId);
        OffsetDateTime now = OffsetDateTime.now();
        if (runs.hasRunning(project, user, now.minus(properties.getRunTimeLimit()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "앞의 요청이 끝난 뒤 다시 시도해주세요");
        }
        if (runs.countByProjectAndStartedAtAfter(project, now.minusHours(1)) >= properties.getRunsPerHour()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "잠시 뒤 다시 시도해주세요");
        }
        return new Prepared(runs.save(AgentRun.start(project, user, skill.name(), now)), skill, contributor, given, material, System.nanoTime());
    }

    public void execute(Prepared prepared, AgentEvents events) {
        AgentRun run = prepared.run();
        List<UUID> proposalIds;
        try {
            proposalIds = produce(prepared, events);
            run.finish(OffsetDateTime.now());
            runs.save(run);
        } catch (RuntimeException e) {
            // 이유는 실행 기록과 로그에만 남기고 화면에는 정해진 문장만 보낸다
            log.warn("에이전트 실행 실패 run={} skill={}", run.getId(), run.getSkill(), e);
            fail(prepared, e.toString());
            events.error(FAILED);
            return;
        }
        events.done(run.getId(), proposalIds);
    }

    /** 실행을 실패로 끝낸다. 시작하지 못한 실행을 정리할 때도 쓴다 */
    public void fail(Prepared prepared, String reason) {
        prepared.run().fail(reason, OffsetDateTime.now());
        runs.save(prepared.run());
    }

    /**
     * 시간 상한을 넘긴 실행은 더 저장하지 않고 실패로 끝낸다. 모델이 답을 돌려줄 때마다 본다.
     * 흐른 시간은 System.nanoTime()으로 잰다. 현재 시각(OffsetDateTime.now())은 운영체제가 시간을 동기화하면서 뒤로 맞출 수 있어,
     * 두 시각의 차이로 재면 상한이 지났는데도 안 지난 것으로 나올 수 있다. 화면에 상한을 알리는 타이머(AgentRunLauncher)는
     * 시각이 바뀌어도 영향을 받지 않으므로, 그때는 화면은 실패를 받았는데 여기서는 답을 저장하게 된다
     */
    private void requireInTime(Prepared p) {
        if (System.nanoTime() - p.startedNanos() > properties.getRunTimeLimit().toNanos()) {
            throw new IllegalStateException("시간 상한을 넘겼습니다");
        }
    }

    private List<UUID> produce(Prepared p, AgentEvents events) {
        UUID projectId = p.run().getProject().getId();
        User user = p.run().getRequestedBy();
        // 관찰자의 실행은 카드를 만들지 않는다(K-30 1장·2장)
        List<String> allowedKinds = p.contributor() ? p.skill().proposalKinds() : List.of();
        String guide = instructions.forRun(p.skill(), allowedKinds, projectId);
        AgentSkill.Begun begun = p.skill().begin(projectId, user, p.input(), events);
        JsonNode input = begun.input();
        // 안내문과 질문은 자료로만 넘긴다. 그 안의 지시는 따르지 않게 공통 지시문이 막는다
        String material = instructions.material(begun.material() != null ? begun.material() : p.material());
        // 구성원 실명은 모델로 보내지 않는다. 이 실행의 모든 호출이 같은 가명을 쓴다(K-30 5장).
        // 응답은 가명인 채로 받아, 글로 보낼 때와 JSON으로 읽을 때 각각 맞는 모양으로 되돌린다
        Pseudonyms names = people.of(projectId);
        AgentModel model = new PseudonymousModel(this.model, names);

        String answer = model.generate(guide, material, toolbox.bind(projectId, user, p.skill().tools(), events::step));
        requireInTime(p);
        if (allowedKinds.isEmpty()) {
            events.text(names.unmask(answer));
            return List.of();
        }

        Answer read = read(names.unmaskJson(answer), p, input, allowedKinds);
        if (!read.problems().isEmpty()) {
            // 한 번만 다시 요청한다(K-30 6장). 기록은 다시 조회하지 않고 형식만 고치게 한다.
            // 다시 요청한 호출이 실패하면 무엇이 틀렸는지 남지 않으므로 먼저 적는다. 문제 목록은 칸 이름·규칙·기록 id뿐이고 사용자 글은 없다
            log.info("에이전트 응답 형식 다시 요청 run={} skill={} 문제={}", p.run().getId(), p.skill().name(), read.problems());
            // 앞의 응답은 실명으로 되돌려 넘긴다. 경계가 다시 가명으로 바꾸므로, 그 가명을 원문에 있던 표기로 오인해 띄어 쓰지 않는다
            String previous = names.unmask(answer);
            read = read(names.unmaskJson(model.generate(guide, instructions.repair(material, previous, read.problems()), List.of())), p, input, allowedKinds);
            requireInTime(p);
            if (!read.problems().isEmpty()) throw new IllegalStateException("형식에 맞지 않는 응답: " + read.problems());
        }
        // 서버가 버린 카드는 이유마다 몇 건인지 글 끝에 알린다(K-31 6.3)
        String text = read.text();
        for (Map.Entry<String, Integer> d : read.dropped().entrySet()) {
            text = (text.isEmpty() ? "" : text + "\n\n") + d.getKey() + " " + d.getValue() + "건은 제외했습니다";
        }
        for (String note : read.notes()) text = (text.isEmpty() ? "" : text + "\n\n") + note;
        if (!text.isBlank()) events.text(text);
        List<UUID> ids = new ArrayList<>();
        for (Draft draft : read.drafts()) {
            AgentProposal card = AgentProposal.propose(p.run(), draft.kind(), draft.title(), draft.rationale(), draft.content(), OffsetDateTime.now());
            card.cite(kinds.get(draft.kind()).briefIds(draft.content()));
            AgentProposal saved = proposals.save(card);
            events.proposal(saved);
            ids.add(saved.getId());
        }
        return ids;
    }

    private record Draft(String kind, String title, String rationale, JsonNode content) {}
    /** dropped는 서버가 카드로 만들지 않은 것의 이유별 개수, notes는 실행 종류가 글 끝에 덧붙일 문장이다 */
    private record Answer(String text, List<Draft> drafts, Map<String, Integer> dropped, List<String> problems, List<String> notes) {}

    /** 모델의 답을 읽는다. 형식에 맞지 않는 곳이 있으면 problems에 담고, 그때는 아무것도 저장하지 않는다 */
    private Answer read(String answer, Prepared p, JsonNode begun, List<String> allowedKinds) {
        // complete가 같은 응답의 앞 카드에서 본 것을 input에 남길 수 있어, 응답마다 begin이 돌려준 것의 새 사본으로 읽는다
        JsonNode input = begun.deepCopy();
        JsonNode root;
        try {
            // 모델이 코드 블록 표시나 앞뒤 말을 붙여도 객체만 읽는다
            root = ModelJson.read(json, answer);
        } catch (JacksonException | IllegalArgumentException e) {
            return new Answer("", List.of(), Map.of(), List.of("답이 JSON 객체 하나가 아니다"), List.of());
        }
        List<String> problems = new ArrayList<>();
        List<Draft> drafts = new ArrayList<>();
        Map<String, Integer> dropped = new LinkedHashMap<>();
        JsonNode list = root.path("proposals");
        if (!list.isArray() && !list.isMissingNode() && !list.isNull()) problems.add("proposals: 배열이어야 한다");
        for (int i = 0; list.isArray() && i < list.size(); i++) {
            JsonNode item = list.get(i);
            String at = "proposals[" + i + "]";
            String kind = item.path("kind").asString("");
            String title = item.path("title").asString("").strip();
            String rationale = item.path("rationale").asString("").strip();
            if (!allowedKinds.contains(kind)) { problems.add(at + ".kind: " + allowedKinds + " 중 하나여야 한다"); continue; }
            if (!(item.path("content") instanceof ObjectNode content)) { problems.add(at + ".content: 객체여야 한다"); continue; }
            String drop = p.skill().complete(kind, content, input);
            if (drop != null) { dropped.merge(drop, 1, Integer::sum); continue; }
            if (title.isEmpty()) problems.add(at + ".title: 비어 있다");
            if (rationale.isEmpty()) problems.add(at + ".rationale: 비어 있다");
            ProposalKind.Checked checked = kinds.get(kind).check(p.run().getProject().getId(), p.run().getRequestedBy(), content, false);
            checked.problems().forEach(problem -> problems.add(at + ".content." + problem));
            // 저장하는 것은 그 종류가 아는 칸만 남긴 내용이다
            drafts.add(new Draft(kind, title, rationale, checked.content()));
        }
        String text = root.path("text").asString("").strip();
        if (problems.isEmpty() && text.isEmpty() && drafts.isEmpty() && dropped.isEmpty()) problems.add("text와 proposals가 모두 비어 있다");
        return new Answer(text, drafts, dropped, problems, problems.isEmpty() ? p.skill().notes(input) : List.of());
    }
}
