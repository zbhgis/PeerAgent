package com.peeragent.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.peeragent.agent.domain.ChatMessage;
import com.peeragent.agent.domain.ChatSession;
import com.peeragent.agent.domain.IntentType;
import com.peeragent.agent.domain.MessageRole;
import com.peeragent.agent.domain.RiskLevel;
import com.peeragent.agent.domain.UserAccount;
import com.peeragent.agent.dto.AgentRunTraceResponse;
import com.peeragent.agent.repository.ChatMessageRepository;
import com.peeragent.agent.repository.ChatSessionRepository;
import com.peeragent.agent.repository.UserAccountRepository;
import com.peeragent.agent.service.AgentRunTraceService;
import com.peeragent.agent.service.agent.AgentAction;
import com.peeragent.agent.service.agent.AgentName;
import com.peeragent.agent.service.agent.AgentRunResult;
import com.peeragent.agent.service.agent.AgentStep;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:peeragent-test;MODE=MySQL;DATABASE_TO_LOWER=TRUE"
})
class AgentApplicationTests {

    @Autowired
    private AgentRunTraceService agentRunTraceService;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private ChatSessionRepository chatSessionRepository;

    @Autowired
    private ChatMessageRepository chatMessageRepository;

    @Test
    void contextLoads() {
    }

    @Test
    void persistsAndReadsAgentRunTrace() {
        UserAccount user = new UserAccount();
        user.setUsername("trace-student");
        user.setDisplayName("Trace Student");
        user.setPassword("encoded");
        user.setRoles(Set.of("ROLE_USER"));
        user = userAccountRepository.save(user);

        ChatSession session = new ChatSession();
        session.setPublicId("trace-session");
        session.setTitle("Trace session");
        session.setUser(user);
        session = chatSessionRepository.save(session);

        ChatMessage message = new ChatMessage();
        message.setUser(user);
        message.setSession(session);
        message.setRole(MessageRole.USER);
        message.setContent("hello trace");
        message = chatMessageRepository.save(message);

        Instant startedAt = Instant.now();
        AgentRunResult result = new AgentRunResult(
                IntentType.CHAT,
                RiskLevel.LOW,
                null,
                List.of(),
                List.of(),
                List.of(),
                "memory loaded",
                null,
                "answer naturally",
                AgentName.COMPANION_AGENT,
                List.of(new AgentStep(
                        1,
                        AgentName.MEMORY_AGENT,
                        AgentAction.READ_MEMORY,
                        "loaded short-term memory",
                        startedAt))
        );

        String traceId = agentRunTraceService
                .saveRun(user, session, message, "hello trace", result, startedAt, Instant.now())
                .getTraceId();

        AgentRunTraceResponse trace = agentRunTraceService.trace(traceId);
        assertThat(trace.sessionId()).isEqualTo("trace-session");
        assertThat(trace.stepCount()).isEqualTo(1);
        assertThat(trace.steps()).singleElement()
                .satisfies(step -> {
                    assertThat(step.agent()).isEqualTo(AgentName.MEMORY_AGENT);
                    assertThat(step.action()).isEqualTo(AgentAction.READ_MEMORY);
                    assertThat(step.observation()).isEqualTo("loaded short-term memory");
                });
        assertThat(agentRunTraceService.tracesForSession("trace-session"))
                .extracting(AgentRunTraceResponse::traceId)
                .contains(traceId);
    }
}
