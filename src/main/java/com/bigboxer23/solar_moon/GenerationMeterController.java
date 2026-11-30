package com.bigboxer23.solar_moon;

import com.bigboxer23.solar_moon.customer.CustomerComponent;
import com.bigboxer23.solar_moon.data.DeviceData;
import com.bigboxer23.solar_moon.ingest.MeterConstants;
import com.bigboxer23.solar_moon.ingest.ObviusIngestComponent;
import com.bigboxer23.solar_moon.web.AuthenticationUtils;
import com.bigboxer23.solar_moon.web.Transaction;
import com.bigboxer23.solar_moon.web.TransactionUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.io.BufferedReader;
import java.io.IOException;
import javax.xml.xpath.XPathExpressionException;
import org.apache.commons.io.IOUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Mirrors solar-moon-ingest-lambda's UploadFunction so this can stand in for it. */
@RestController
@Tag(name = "Generation Meter Controller", description = "Various APIs available for interacting with the meters.")
public class GenerationMeterController implements MeterConstants {
	private static final Logger logger = LoggerFactory.getLogger(GenerationMeterController.class);

	private final CustomerComponent customerComponent;

	private final ObviusIngestComponent obviousIngestComponent;

	public GenerationMeterController() {
		this(IComponentRegistry.customerComponent, IComponentRegistry.obviousIngestComponent);
	}

	GenerationMeterController(CustomerComponent customerComponent, ObviusIngestComponent obviousIngestComponent) {
		this.customerComponent = customerComponent;
		this.obviousIngestComponent = obviousIngestComponent;
	}

	@Transaction
	@Operation(
			summary = "Endpoint to post xml content to body for parsing into device data",
			requestBody = @RequestBody(description = "XML string content to parse"))
	@PostMapping(value = "/upload")
	public ResponseEntity<String> uploadXmlContent(HttpServletRequest servletRequest) {
		String customerId =
				AuthenticationUtils.authenticateRequest(servletRequest.getHeader("Authorization"), customerComponent);
		if (customerId == null) {
			return xmlResponse(XML_FAILURE_RESPONSE, HttpStatus.UNAUTHORIZED);
		}
		try (BufferedReader reader = servletRequest.getReader()) {
			String body = IOUtils.toString(reader);
			if (!obviousIngestComponent.isUpdateEvent(body)) {
				return xmlResponse(XML_SUCCESS_RESPONSE, HttpStatus.OK);
			}
			DeviceData data = obviousIngestComponent.handleDeviceBody(body, customerId);
			if (data == null) {
				// Return OK here because the device will stack the bad request and resend unless we
				// acknowledge we received it
				return xmlResponse(XML_SUCCESS_RESPONSE, HttpStatus.OK);
			}
			TransactionUtil.addDeviceId(data.getDeviceId(), data.getSiteId());
			logger.info("successfully uploaded data: " + data.getDate());
			return xmlResponse(XML_SUCCESS_RESPONSE, HttpStatus.OK);
		} catch (XPathExpressionException | IOException e) {
			// IOException also covers OpenSearch's ResponseException, which the lambda catches
			logger.warn("uploadXmlContent", e);
			return xmlResponse(XML_FAILURE_RESPONSE, HttpStatus.BAD_REQUEST);
		}
	}

	private ResponseEntity<String> xmlResponse(String body, HttpStatus status) {
		HttpHeaders httpHeaders = new HttpHeaders();
		httpHeaders.setContentType(MediaType.TEXT_XML);
		return new ResponseEntity<>(body, httpHeaders, status);
	}
}
