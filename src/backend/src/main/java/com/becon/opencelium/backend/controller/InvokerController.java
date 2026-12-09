/*
 * // Copyright (C) <2020> <becon GmbH>
 * //
 * // This program is free software: you can redistribute it and/or modify
 * // it under the terms of the GNU General Public License as published by
 * // the Free Software Foundation, version 3 of the License.
 * //
 * // This program is distributed in the hope that it will be useful,
 * // but WITHOUT ANY WARRANTY; without even the implied warranty of
 * // MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * // GNU General Public License for more details.
 * //
 * // You should have received a copy of the GNU General Public License
 * // along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

package com.becon.opencelium.backend.controller;

import com.becon.opencelium.backend.database.mysql.entity.Connection;
import com.becon.opencelium.backend.database.mysql.entity.Connector;
import com.becon.opencelium.backend.constant.ExceptionConstant;
import com.becon.opencelium.backend.constant.props.OnlineServicesProps;
import com.becon.opencelium.backend.database.mysql.service.ConnectionService;
import com.becon.opencelium.backend.database.mysql.service.ConnectorService;
import com.becon.opencelium.backend.database.mysql.service.InvokerSyncService;
import com.becon.opencelium.backend.exception.GeneralServiceException;
import com.becon.opencelium.backend.invoker.entity.FunctionInvoker;
import com.becon.opencelium.backend.invoker.entity.Invoker;
import com.becon.opencelium.backend.invoker.parser.InvokerParserImp;
import com.becon.opencelium.backend.invoker.resource.OperationResource;
import com.becon.opencelium.backend.invoker.service.InvokerRepositoryService;
import com.becon.opencelium.backend.invoker.service.InvokerService;
import com.becon.opencelium.backend.mapper.base.Mapper;
import com.becon.opencelium.backend.mapper.mysql.invoker.InvokerMapper;
import com.becon.opencelium.backend.resource.IdentifiersDTO;
import com.becon.opencelium.backend.resource.application.ResultDTO;
import com.becon.opencelium.backend.resource.connector.FunctionDTO;
import com.becon.opencelium.backend.resource.connector.InvokerBulkInstallDTO;
import com.becon.opencelium.backend.resource.connector.InvokerDTO;
import com.becon.opencelium.backend.resource.connector.InvokerXMLResource;
import com.becon.opencelium.backend.resource.error.ErrorResource;
import com.becon.opencelium.backend.utility.PathUtility;
import com.becon.opencelium.backend.utility.Xml;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

@RestController
@Tag(name = "Invoker", description = "Manages operations related to Invoker management")
@RequestMapping(value = "/invoker", produces = MediaType.APPLICATION_JSON_VALUE)
public class InvokerController {
    private final InvokerService invokerService;
    private final InvokerSyncService invokerSyncService;
    private final InvokerRepositoryService invokerRepositoryService;
    private final ConnectorService connectorService;
    private final ConnectionService connectionService;
    private final Mapper<Invoker, InvokerDTO> invokerMapper;
    private final Mapper<FunctionInvoker, FunctionDTO> functionMapper;
    private final OnlineServicesProps onlineServicesProps;

    public InvokerController(
            @Qualifier("invokerServiceImp") InvokerService invokerService,
            @Qualifier("connectorServiceImp") ConnectorService connectorService,
            @Qualifier("connectionServiceImp") ConnectionService connectionService,
            InvokerSyncService invokerSyncService,
            InvokerRepositoryService invokerRepositoryService,
            Mapper<Invoker, InvokerDTO> invokerMapper,
            Mapper<FunctionInvoker, FunctionDTO> functionMapper,
            OnlineServicesProps onlineServicesProps
    ) {
        this.invokerService = invokerService;
        this.invokerSyncService = invokerSyncService;
        this.invokerRepositoryService = invokerRepositoryService;
        this.connectorService = connectorService;
        this.connectionService = connectionService;
        this.invokerMapper = invokerMapper;
        this.functionMapper = functionMapper;
        this.onlineServicesProps = onlineServicesProps;
    }

    @Operation(summary = "Retrieves an 'invoker' based on the provided invoker 'name'")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Invoker has been successfully retrieved",
                    content = @Content(schema = @Schema(implementation = InvokerDTO.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @GetMapping("/{name}")
    public ResponseEntity<?> get(@PathVariable String name) throws Exception {
        InvokerDTO invokerResources = invokerMapper.toDTO(invokerService.findByName(name));
        return ResponseEntity.ok(setManualChangeValue(invokerResources));
    }

    @Operation(summary = "Retrieves the raw XML file of an invoker by its 'name', exactly as it is stored "
            + "in the invoker folder")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Raw invoker XML",
                    content = @Content(mediaType = MediaType.APPLICATION_XML_VALUE,
                            schema = @Schema(type = "string"))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "404",
                    description = "No invoker file declares that name",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @GetMapping(value = "/{name}/xml",
            produces = {MediaType.APPLICATION_XML_VALUE, MediaType.APPLICATION_JSON_VALUE})
    public ResponseEntity<byte[]> getRawXml(@PathVariable String name) {
        // JSON stays producible so that a 404 can still be rendered as an ErrorResource.
        byte[] xml = invokerService.findRawXmlByName(name)
                .orElseThrow(() -> new GeneralServiceException(HttpStatus.NOT_FOUND,
                        ExceptionConstant.INVOKER_NOT_FOUND, "Invoker '" + name + "' not found."));
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_XML)
                .body(xml);
    }

    @Operation(
        summary = "Retrieves all invokers",
        parameters = {
            @Parameter(
                    name = "opsIncluded",
                    description = "Whether to include operations for each invoker",
                    example = "false",
                    schema = @Schema(defaultValue = "true")
            )
        }
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "List of Invokers have been successfully retrieved",
                    content = @Content(array = @ArraySchema(schema = @Schema(implementation = InvokerDTO.class)))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @GetMapping("/all")
    public ResponseEntity<List<InvokerDTO>> getAll(@RequestParam(name = "opsIncluded", defaultValue = "true") boolean opsIncluded) throws Exception {
        List<Invoker> invokers = invokerService.findAll();
        InvokerMapper invokerMappers = (InvokerMapper) invokerMapper;
        List<InvokerDTO> invokerDTOS = invokers.stream()
                .map(invoker -> opsIncluded
                        ? invokerMappers.toDTO(invoker)
                        : invokerMappers.toDTONoOps(invoker))
                .map(this::setManualChangeValue)
                .collect(Collectors.toList());
        return ResponseEntity.ok(invokerDTOS);
    }

    @Operation(summary = "Downloads all invoker files from the configured remote repository "
            + "(opencelium.invoker-repository) and installs them into the runtime invoker folder. "
            + "Existing local files are overwritten, new ones are added, invokers that exist only "
            + "locally are left untouched. Returns the metadata of the installed invokers "
            + "(without operations) plus the files that were rejected.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Invokers have been downloaded and installed. If online services are disabled,"
                            + " property 'result' contains a message explaining how to enable them",
                    content = @Content(schema = @Schema(implementation = InvokerBulkInstallDTO.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "502",
                    description = "The remote repository could not be reached",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @PostMapping("/remote")
    public ResponseEntity<?> downloadInvokersFromRepository() {
        if (!onlineServicesProps.isServiceActive()) {
            return ResponseEntity.ok(ResultDTO.of(OnlineServicesProps.DISABLED_MESSAGE));
        }
        InvokerRepositoryService.DownloadResult result = invokerRepositoryService.downloadAll();

        InvokerMapper mapper = (InvokerMapper) invokerMapper;
        List<InvokerDTO> installed = result.installed().stream()
                .map(invokerService::findByName)
                .map(mapper::toDTONoOps)
                .map(this::setManualChangeValue)
                .collect(Collectors.toList());
        List<InvokerBulkInstallDTO.FailedFileDTO> failed = result.failed().stream()
                .map(f -> new InvokerBulkInstallDTO.FailedFileDTO(f.fileName(), f.reason()))
                .collect(Collectors.toList());
        return ResponseEntity.ok(new InvokerBulkInstallDTO(installed, failed));
    }

    @Operation(summary = "Checks by name whether an invoker exist or not")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Property 'result' contains a boolean value true(exists) or false(not exists)",
                    content = @Content(schema = @Schema(implementation = ResultDTO.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @GetMapping("/exists/{invokerName}")
    public ResponseEntity<ResultDTO<Boolean>> existsByName(@PathVariable String invokerName) throws Exception {
        Boolean result = invokerService.existsByName(invokerName);
        ResultDTO<Boolean> resultDTO = new ResultDTO<>(result);
        return ResponseEntity.ok(resultDTO);
    }

    @Operation(summary = "Checks by filename whether an invoker exist or not")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Property 'result' contains a boolean value true(exists) or false(not exists)",
                    content = @Content(schema = @Schema(implementation = ResultDTO.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @GetMapping("/file/exists/{fileName}")
    public ResponseEntity<ResultDTO<Boolean>> existsByFileName(@PathVariable String fileName) throws Exception {
        Boolean result = invokerService.existsByFileName(fileName);
        ResultDTO<Boolean> resultDTO = new ResultDTO<>(result);
        return ResponseEntity.ok(resultDTO);
    }

    @Operation(summary = "Creates new invoker")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Invoker has been successfully created",
                    content = @Content(schema = @Schema(implementation = InvokerDTO.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> save(@RequestBody InvokerXMLResource invokerXMLResource) throws Exception {
        Document doc = convertStringToXMLDocument(invokerXMLResource.getXml());
        Objects.requireNonNull(doc);

        // The name becomes a file name ('<name>.xml') and the key connectors refer to, so the
        // service validates and normalizes it before anything is written to disk.
        String filename = invokerService.createInvokerFile(doc);

        // update sync information for new invoker file
        invokerSyncService.updateSync(filename);

        try {
            invokerService.refresh();
        } catch (Exception e) {
            delete(filename);
            throw new RuntimeException(e);
        }

        Invoker invoker = invokerService.findByName(filename);

        if (invoker.getOperations() == null) {
            delete(filename);
            throw new RuntimeException("Invoker should contain at least one Operation.");
        }
        InvokerDTO invokerDTO = invokerMapper.toDTO(invoker);
        return ResponseEntity.ok().body(invokerDTO);
    }

    @Operation(summary = "Validates whether an invoker is used in connection or in connector")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Property 'result' contains a boolean value true(has dependency) or false(no dependency)",
                    content = @Content(schema = @Schema(implementation = ResultDTO.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @GetMapping("/{name}/dependency")
    public ResponseEntity<ResultDTO<Boolean>> hasDependency(@PathVariable String name) {
        Boolean result = connectorService.existByInvoker(name);
        ResultDTO<Boolean> resultDTO = new ResultDTO<>(result);
        return ResponseEntity.ok(resultDTO);
    }

    @Operation(summary = "Deletes an invoker by provided invoker 'name' and removes all dependencies")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Invoker has been successfully removed",
                    content = @Content),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @DeleteMapping("/{invokerName}/force")
    public ResponseEntity<?> deleteForce(@PathVariable String invokerName) {
        List<Connector> connector = connectorService.findAllByInvoker(invokerName);
        connectorService.deleteByInvoker(invokerName);
        connector.forEach(ctor -> {
            List<Connection> ctions = connectionService.findAllByConnectorId(ctor.getId());
            if (ctions == null) {
                return;
            }
            ctions.forEach(ction -> {
                connectionService.deleteAndTrackIt(ction.getId());
            });
        });
        invokerService.delete(invokerName);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Deletes an invoker by provided invoker 'name'. If invoker has dependencies then throws exception.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Invoker has been successfully removed",
                    content = @Content),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @DeleteMapping("/{name}")
    public ResponseEntity<?> delete(@PathVariable String name) {
        if (connectorService.existByInvoker(name)) {
            throw new RuntimeException("Couldn't delete because invoker '" + name + "' has references to connector and connection. ");
        }
        invokerService.deleteInvokerFile(name);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Deletes a collection of invokers based on the provided list of their corresponding 'names'.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "204",
                    description = "List of Invokers have been successfully removed"),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @PutMapping(path = "list/delete", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> deleteInvokerListByNames(@RequestBody IdentifiersDTO<String> invokerNames) {
        invokerNames.getIdentifiers().forEach(invokerService::delete);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Modifies fields in operations by providing invoker name and by accepting 'Operation' data in the request body")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Field in operation hase been successfully modified",
                    content = @Content(schema = @Schema(implementation = FunctionDTO.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @PostMapping(value = "/{invokerName}/xml", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<FunctionDTO> updateField(@PathVariable String invokerName,
                                                   @RequestBody OperationResource operationResource) {
        try {
            Document invoker = invokerService.getDocument(invokerName + ".xml");
            Xml xml = new Xml(invoker, invokerName + ".xml");
            String path = operationResource.getPath();
            String method = operationResource.getMethod();

            // /invoker/.../.../f1/f2/f3
            String xpath = PathUtility.convertToXpath(path, method);
            xml.addFields(xpath, operationResource);
            xml.save();
            invokerService.save(invoker);

            NodeList methodNode = xml.getNodeListByXpath(PathUtility.getXPathTillMethod(method));
            InvokerParserImp invokerParserImp = new InvokerParserImp(invoker);
            FunctionInvoker functionInvoker = invokerParserImp.getFunctions(methodNode).get(0);
            FunctionDTO resource = functionMapper.toDTO(functionInvoker);

            // delete invoker sync record
            invokerSyncService.updateSync(invokerName);

            return ResponseEntity.ok(resource);
        } catch (Exception ex) {
            ex.printStackTrace();
            throw new RuntimeException(ex);
        }
    }

    @Operation(summary = "Refreshes all invoker files")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Success"),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @GetMapping("/refresh")
    public ResponseEntity<?> refresh() {
        invokerService.refresh();
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "Synchronises invokers in memory with invokers on the server and returns all invokers")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Success"),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @GetMapping("/synchronisation")
    public ResponseEntity<List<InvokerDTO>> synchronise() {
        List<InvokerDTO> invokerDTOS = invokerService.synchronise()
                .stream().map(invokerMapper::toDTO)
                .map(this::setManualChangeValue)
                .collect(Collectors.toList());

        return ResponseEntity.ok(invokerDTOS);
    }

    @Operation(summary = "Syncs all invoker files with Service Portal. "
            + "Manually modified invoker files are skipped; use 'sync-force' to overwrite them.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "204",
                    description = "Invoker files have been successfully synced with Service Portal",
                    content = @Content),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @PutMapping("/sync")
    public ResponseEntity<?> syncAll() {
        if (!onlineServicesProps.isServiceActive()) {
            return ResponseEntity.ok(ResultDTO.of(OnlineServicesProps.DISABLED_MESSAGE));
        }
        invokerSyncService.syncInvokers();
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Syncs one invoker file with Service Portal by invoker 'name'")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Invoker has been successfully synced with Service Portal",
                    content = @Content),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @PutMapping("/{invokerName}/sync-force")
    public ResponseEntity<?> syncForce(@PathVariable String invokerName) {
        if (!onlineServicesProps.isServiceActive()) {
            return ResponseEntity.ok(ResultDTO.of(OnlineServicesProps.DISABLED_MESSAGE));
        }
        invokerSyncService.forceSync(invokerName);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Syncs invoker files with Service Portal by list of their corresponding 'name's.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "204",
                    description = "List of Invokers have been successfully synced with Service Portal"),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "500",
                    description = "Internal Error",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
    })
    @PutMapping(path = "list/sync-force", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> syncForceByNames(@RequestBody IdentifiersDTO<String> invokerNames) {
        if (!onlineServicesProps.isServiceActive()) {
            return ResponseEntity.ok(ResultDTO.of(OnlineServicesProps.DISABLED_MESSAGE));
        }
        invokerNames.getIdentifiers().forEach(invokerSyncService::forceSync);
        return ResponseEntity.noContent().build();
    }


    private static Document convertStringToXMLDocument(String xmlString) {
        //Parser that produces DOM object trees from XML content
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();

        //API to obtain DOM Document instance
        DocumentBuilder builder = null;
        try {
            //Create DocumentBuilder with default configuration
            builder = factory.newDocumentBuilder();

            //Parse the content to Document object
            Document doc = builder.parse(new InputSource(new StringReader(xmlString)));
            return doc;
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }
    
    private InvokerDTO setManualChangeValue(InvokerDTO dto) {
        dto.setHasManualSync(invokerSyncService.isManuallyModified(dto.getName()));

        return dto;
    }
}
