package com.bigboxer23.solar_moon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bigboxer23.solar_moon.customer.CustomerComponent;
import com.bigboxer23.solar_moon.data.Customer;
import com.bigboxer23.solar_moon.data.DeviceData;
import com.bigboxer23.solar_moon.ingest.MeterConstants;
import com.bigboxer23.solar_moon.ingest.ObviusIngestComponent;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.Optional;
import javax.xml.xpath.XPathExpressionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.opensearch.client.ResponseException;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

/** Covers the same paths as solar-moon-ingest-lambda's UploadFunction. */
public class TestGenerationMeterController implements MeterConstants {
	private static final String ACCESS_KEY = "access-key";

	private static final String CUSTOMER_ID = "customer-1";

	private static final String BODY = "<xml/>";

	private CustomerComponent customerComponent;

	private ObviusIngestComponent ingestComponent;

	private GenerationMeterController controller;

	@BeforeEach
	public void setUp() {
		customerComponent = mock(CustomerComponent.class);
		ingestComponent = mock(ObviusIngestComponent.class);
		when(customerComponent.findCustomerIdByAccessKey(anyString())).thenReturn(Optional.empty());
		when(customerComponent.findCustomerIdByAccessKey(ACCESS_KEY))
				.thenReturn(Optional.of(new Customer(CUSTOMER_ID)));
		controller = new GenerationMeterController(customerComponent, ingestComponent);
	}

	@AfterEach
	public void tearDown() {
		MDC.clear();
	}

	@Test
	public void missingAuthIsUnauthorized() {
		assertResponse(controller.uploadXmlContent(request(null)), HttpStatus.UNAUTHORIZED, XML_FAILURE_RESPONSE);
		verifyNoInteractions(customerComponent, ingestComponent);
	}

	@Test
	public void unknownAccessKeyIsUnauthorized() {
		assertResponse(
				controller.uploadXmlContent(request(basicAuth("wrong-key"))),
				HttpStatus.UNAUTHORIZED,
				XML_FAILURE_RESPONSE);
		verifyNoInteractions(ingestComponent);
	}

	@Test
	public void nonUpdateEventIsAcknowledgedWithoutIngesting() throws Exception {
		when(ingestComponent.isUpdateEvent(BODY)).thenReturn(false);
		assertResponse(
				controller.uploadXmlContent(request(basicAuth(ACCESS_KEY))), HttpStatus.OK, XML_SUCCESS_RESPONSE);
		verify(ingestComponent, never()).handleDeviceBody(any(), any());
	}

	@Test
	public void unparseableDataIsStillAcknowledged() throws Exception {
		when(ingestComponent.isUpdateEvent(BODY)).thenReturn(true);
		when(ingestComponent.handleDeviceBody(BODY, CUSTOMER_ID)).thenReturn(null);
		assertResponse(
				controller.uploadXmlContent(request(basicAuth(ACCESS_KEY))), HttpStatus.OK, XML_SUCCESS_RESPONSE);
		assertNull(MDC.get("device.id"));
	}

	@Test
	public void successfulUploadRecordsDeviceOnTransaction() throws Exception {
		DeviceData data = new DeviceData();
		data.setDeviceId("device-1");
		data.setSiteId("site-1");
		data.setDate(new Date());
		when(ingestComponent.isUpdateEvent(BODY)).thenReturn(true);
		when(ingestComponent.handleDeviceBody(BODY, CUSTOMER_ID)).thenReturn(data);
		assertResponse(
				controller.uploadXmlContent(request(basicAuth(ACCESS_KEY))), HttpStatus.OK, XML_SUCCESS_RESPONSE);
		assertEquals("device-1", MDC.get("device.id"));
		assertEquals("site-1", MDC.get("site.id"));
	}

	@Test
	public void xpathFailureIsBadRequest() throws Exception {
		when(ingestComponent.isUpdateEvent(BODY)).thenThrow(new XPathExpressionException("bad xml"));
		assertResponse(
				controller.uploadXmlContent(request(basicAuth(ACCESS_KEY))),
				HttpStatus.BAD_REQUEST,
				XML_FAILURE_RESPONSE);
	}

	@Test
	public void openSearchFailureIsBadRequest() throws Exception {
		when(ingestComponent.isUpdateEvent(BODY)).thenReturn(true);
		when(ingestComponent.handleDeviceBody(BODY, CUSTOMER_ID)).thenThrow(ResponseException.class);
		assertResponse(
				controller.uploadXmlContent(request(basicAuth(ACCESS_KEY))),
				HttpStatus.BAD_REQUEST,
				XML_FAILURE_RESPONSE);
	}

	private static MockHttpServletRequest request(String authHeader) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/upload");
		if (authHeader != null) {
			request.addHeader("Authorization", authHeader);
		}
		request.setContent(BODY.getBytes(StandardCharsets.UTF_8));
		return request;
	}

	private static String basicAuth(String accessKey) {
		return "Basic " + Base64.getEncoder().encodeToString(("user:" + accessKey).getBytes(StandardCharsets.UTF_8));
	}

	private static void assertResponse(ResponseEntity<String> response, HttpStatus status, String body) {
		assertEquals(status, response.getStatusCode());
		assertEquals(body, response.getBody());
		assertEquals(MediaType.TEXT_XML, response.getHeaders().getContentType());
	}
}
