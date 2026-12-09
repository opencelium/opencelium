package com.becon.opencelium.backend.unit.mapper.execution;

import static com.becon.opencelium.backend.testutil.fixture.ConnectionMngFixture.aMethod;
import static com.becon.opencelium.backend.testutil.fixture.ConnectionMngFixture.aWorkflowWith;
import static com.becon.opencelium.backend.testutil.fixture.ConnectorFixture.PUBLIC;
import static com.becon.opencelium.backend.testutil.fixture.ConnectorFixture.aConnector;
import static com.becon.opencelium.backend.testutil.fixture.ConnectorFixture.aFunction;
import static com.becon.opencelium.backend.testutil.fixture.ConnectorFixture.aRequiredField;
import static com.becon.opencelium.backend.testutil.fixture.ConnectorFixture.aStoredField;
import static com.becon.opencelium.backend.testutil.fixture.ConnectorFixture.anInvokerRequiring;
import static com.becon.opencelium.backend.testutil.fixture.GlobalVariableFixture.aSnapshotOf;
import static com.becon.opencelium.backend.testutil.fixture.GlobalVariableFixture.anOpenEntry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.becon.opencelium.backend.constant.ConnectionConstants;
import com.becon.opencelium.backend.database.mongodb.entity.ConnectionMng;
import com.becon.opencelium.backend.database.mongodb.entity.MethodConnectorMng;
import com.becon.opencelium.backend.database.mongodb.entity.MethodMng;
import com.becon.opencelium.backend.database.mysql.service.ConnectorService;
import com.becon.opencelium.backend.enums.OpType;
import com.becon.opencelium.backend.execution.globalvariable.GlobalVariableSnapshot;
import com.becon.opencelium.backend.invoker.entity.FunctionInvoker;
import com.becon.opencelium.backend.invoker.entity.Invoker;
import com.becon.opencelium.backend.invoker.entity.Pagination;
import com.becon.opencelium.backend.invoker.service.InvokerService;
import com.becon.opencelium.backend.mapper.execution.ConnectionExMapper;
import com.becon.opencelium.backend.mapper.execution.ConnectorExMapper;
import com.becon.opencelium.backend.mapper.execution.FieldBindExMapper;
import com.becon.opencelium.backend.mapper.execution.OperationExMapper;
import com.becon.opencelium.backend.mapper.execution.OperatorExMapper;
import com.becon.opencelium.backend.resource.execution.ConnectionEx;
import com.becon.opencelium.backend.resource.execution.OperationDTO;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Unit tests for {@link ConnectionExMapper}: what a run gets for the connectors of its workflow.
 *
 * <p>The {@link ConnectorExMapper} is the real one over mocked services, so a connector field
 * goes through the same steps as in a run; the mappers of methods, operators and field bindings
 * are mocked and give nothing, unless a test hands out the operations its methods map to.
 *
 * <p>Run with: ./gradlew test --tests "*.ConnectionExMapperTest"
 */
@DisplayName("ConnectionExMapper — unit")
@ExtendWith(MockitoExtension.class)
class ConnectionExMapperTest {

    private static final int CMDB_ID = 3;
    private static final String INVOKER = "idoit";
    private static final String GET_OBJECTS = "getObjects";

    @Mock
    ConnectorService connectorService;

    @Mock
    OperationExMapper operationExMapper;

    @Mock
    OperatorExMapper operatorExMapper;

    @Mock
    InvokerService invokerService;

    @Mock
    FieldBindExMapper fieldBindExMapper;

    private ConnectionExMapper mapper;

    @BeforeEach
    void setUp() {
        mapper = new ConnectionExMapper(
                new ConnectorExMapper(connectorService, operationExMapper, operatorExMapper, invokerService),
                fieldBindExMapper);
    }

    @Test
    @DisplayName("toEntity — the connector of a method gets the global variables of its fields from the snapshot "
            + "of the run")
    void toEntityReadsConnectorFieldsWithRunSnapshotWhenMethodsHaveConnectors() {
        ConnectionMng workflow = aWorkflowWith(aMethodOfConnector(CMDB_ID));
        workflow.getFromConnector().setConnectorId(ConnectionConstants.DEFAULT_CONNECTOR_ID);
        when(connectorService.getById(CMDB_ID)).thenReturn(
                aConnector(CMDB_ID, INVOKER, aStoredField("url", "{{global.idoitUrl}}/api", PUBLIC)));
        when(invokerService.findByName(INVOKER))
                .thenReturn(anInvokerRequiring(INVOKER, aRequiredField("url", null, PUBLIC)));
        GlobalVariableSnapshot runSnapshot = aSnapshotOf(anOpenEntry("idoitUrl", "https://cmdb.example.test"));

        ConnectionEx connectionEx = mapper.toEntity(workflow, runSnapshot);

        assertThat(connectionEx.getConnectors().get(CMDB_ID).getRequiredData())
                .containsExactly(entry("url", "https://cmdb.example.test/api"));
    }

    @Test
    @DisplayName("toEntity — a method of the default connector whose operation pages gets the operation's "
            + "own pagination")
    void toEntityGivesOperationPaginationWhenDefaultMethodOperationIsPaged() {
        Pagination operationPagination = aPagination();
        ConnectionMng workflow = aDefaultWorkflowWith(aMethodOfConnector(CMDB_ID));
        givenConnectorWithOperation(aPagedFunction(GET_OBJECTS, operationPagination), aPagination());
        OperationDTO operation = givenOperations(workflow, anOperation(GET_OBJECTS, CMDB_ID)).get(0);

        mapper.toEntity(workflow, GlobalVariableSnapshot.empty());

        assertThat(operation.getOperationType()).isEqualTo(OpType.PAGINATION);
        assertThat(operation.getPagination()).isSameAs(operationPagination);
    }

    @Test
    @DisplayName("toEntity — a method of the default connector whose paged operation has no pagination of its "
            + "own gets the invoker's")
    void toEntityGivesInvokerPaginationWhenDefaultMethodPagedOperationHasNone() {
        Pagination invokerPagination = aPagination();
        ConnectionMng workflow = aDefaultWorkflowWith(aMethodOfConnector(CMDB_ID));
        givenConnectorWithOperation(aPagedFunction(GET_OBJECTS, null), invokerPagination);
        OperationDTO operation = givenOperations(workflow, anOperation(GET_OBJECTS, CMDB_ID)).get(0);

        mapper.toEntity(workflow, GlobalVariableSnapshot.empty());

        assertThat(operation.getOperationType()).isEqualTo(OpType.PAGINATION);
        assertThat(operation.getPagination()).isSameAs(invokerPagination);
    }

    @Test
    @DisplayName("toEntity — a method of the default connector whose operation has no type is not paged")
    void toEntityLeavesDefaultMethodUnpagedWhenOperationHasNoType() {
        ConnectionMng workflow = aDefaultWorkflowWith(aMethodOfConnector(CMDB_ID));
        givenConnectorWithOperation(aFunction(GET_OBJECTS, "GET", "{url}/objects"), aPagination());
        OperationDTO operation = givenOperations(workflow, anOperation(GET_OBJECTS, CMDB_ID)).get(0);

        mapper.toEntity(workflow, GlobalVariableSnapshot.empty());

        assertThat(operation.getOperationType()).isNull();
        assertThat(operation.getPagination()).isNull();
    }

    @Test
    @DisplayName("toEntity — a plain request of the default connector, with no connector, is not paged")
    void toEntityLeavesMethodUnpagedWhenDefaultMethodHasNoConnector() {
        ConnectionMng workflow = aDefaultWorkflowWith(aMethod("#FFCFB5", "0", "plain", "https://example.test"));
        OperationDTO operation = givenOperations(workflow, anOperation("plain", null)).get(0);

        mapper.toEntity(workflow, GlobalVariableSnapshot.empty());

        assertThat(operation.getOperationType()).isNull();
        assertThat(operation.getPagination()).isNull();
        verifyNoInteractions(connectorService, invokerService);
    }

    @Test
    @DisplayName("toEntity — a method under a real fromConnector whose operation pages gets the operation's "
            + "own pagination")
    void toEntityGivesOperationPaginationWhenFromConnectorMethodOperationIsPaged() {
        Pagination operationPagination = aPagination();
        ConnectionMng workflow = aWorkflowWith(aMethod("#FFCFB5", "0", GET_OBJECTS, "{url}/objects"));
        workflow.getFromConnector().setConnectorId(CMDB_ID);
        givenConnectorWithOperation(aPagedFunction(GET_OBJECTS, operationPagination), aPagination());
        OperationDTO operation = anOperation(GET_OBJECTS, null);
        when(operationExMapper.toOperationAll(workflow.getFromConnector().getMethods(), INVOKER))
                .thenReturn(List.of(operation));

        mapper.toEntity(workflow, GlobalVariableSnapshot.empty());

        assertThat(operation.getOperationType()).isEqualTo(OpType.PAGINATION);
        assertThat(operation.getPagination()).isSameAs(operationPagination);
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    /** A workflow in the 5.0 form: every method under the default connector. */
    private static ConnectionMng aDefaultWorkflowWith(MethodMng... methods) {
        ConnectionMng workflow = aWorkflowWith(methods);
        workflow.getFromConnector().setConnectorId(ConnectionConstants.DEFAULT_CONNECTOR_ID);
        return workflow;
    }

    /** Stubs connector {@code CMDB_ID} with an invoker that has {@code function} and {@code pagination}. */
    private void givenConnectorWithOperation(FunctionInvoker function, Pagination pagination) {
        Invoker invoker = anInvokerRequiring(INVOKER);
        invoker.setOperations(List.of(function));
        invoker.setPagination(pagination);
        when(connectorService.getById(CMDB_ID)).thenReturn(aConnector(CMDB_ID, INVOKER));
        when(invokerService.findByName(INVOKER)).thenReturn(invoker);
    }

    /** Stubs the methods of the default connector to map to {@code operations}. */
    private List<OperationDTO> givenOperations(ConnectionMng workflow, OperationDTO... operations) {
        List<OperationDTO> mapped = List.of(operations);
        when(operationExMapper.toOperationAll(workflow.getFromConnector().getMethods(), null)).thenReturn(mapped);
        return mapped;
    }

    private static FunctionInvoker aPagedFunction(String name, Pagination pagination) {
        FunctionInvoker function = aFunction(name, "GET", "{url}/objects");
        function.setType(OpType.PAGINATION.getValue());
        function.setPagination(pagination);
        return function;
    }

    private static Pagination aPagination() {
        return new Pagination(List.of());
    }

    private static OperationDTO anOperation(String name, Integer connectorId) {
        OperationDTO operation = new OperationDTO();
        operation.setName(name);
        operation.setConnectorId(connectorId);
        return operation;
    }

    /** A method that is sent through connector {@code connectorId}, the way a 5.0 workflow stores it. */
    private static MethodMng aMethodOfConnector(int connectorId) {
        MethodConnectorMng connector = new MethodConnectorMng();
        connector.setConnectorId(connectorId);

        MethodMng method = aMethod("#FFCFB5", "0", "getObjects", "{url}/objects");
        method.setConnector(connector);
        return method;
    }
}
