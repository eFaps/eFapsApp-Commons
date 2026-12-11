/*
 * Copyright © 2003 - 2024 The eFaps Team (-)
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
package org.efaps.esjp.erp.rest.modules;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.efaps.admin.program.esjp.EFapsApplication;
import org.efaps.admin.program.esjp.EFapsUUID;
import org.efaps.admin.ui.Module;
import org.efaps.esjp.common.parameter.ParameterUtil;
import org.efaps.esjp.ui.rest.dto.PayloadDto;
import org.efaps.esjp.ui.rest.dto.ValueDto;
import org.efaps.esjp.ui.util.FileUtil;
import org.efaps.util.EFapsException;
import org.efaps.util.cache.CacheReloadException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;

@EFapsUUID("66384c77-abe5-4bd5-abf5-89d972f583c8")
@EFapsApplication("eFapsApp-Commons")
@Path("/ui/modules/filtered-report")
public class FilteredReportController
{

    private static final Logger LOG = LoggerFactory.getLogger(FilteredReportController.class);

    @Path("/{id}")
    @GET
    @Produces({ MediaType.APPLICATION_JSON })
    public Response getReport(@PathParam("id") final String moduleId,
                              @Context UriInfo uriInfo)
        throws EFapsException
    {
        final var queryParams = uriInfo.getQueryParameters();
        String htmlContent = null;
        String downloadKey = null;

        final var provider = evalProvider(moduleId);
        provider.setFilterMap(evalFilterMap(queryParams, provider));
        final var filters = provider.getFilters();

        final var parameter = ParameterUtil.instance();
        final var report = provider.getReport(parameter);

        if (queryParams.containsKey("mime")) {
            final var mime = queryParams.get("mime").get(0);
            report.setFileName(report.getDBProperty("FileName"));
            File file = null;
            if ("xls".equalsIgnoreCase(mime)) {
                file = report.getExcel(parameter);
            } else if ("pdf".equalsIgnoreCase(mime)) {
                file = report.getPDF(parameter);
            }
            downloadKey = FileUtil.put(file);
        } else {
            htmlContent = report.getHtml(parameter, true);
        }
        return Response.ok(FilteredReportDto.builder()
                        .withReport(htmlContent)
                        .withDownloadKey(downloadKey)
                        .withExportPdf(provider.isExportPdf())
                        .withExportXls(provider.isExportXls())
                        .withFilters(filters).build())
                        .build();
    }

    protected Map<String, Object> evalFilterMap(final MultivaluedMap<String, String> queryParams,
                                                final IFilteredReportProvider provider)
        throws EFapsException
    {
        LOG.debug("evaluating Filter map");
        final Map<String, Object> ret = new HashMap<>();
        final var filterDefintions = provider.getFilterDefinitions().stream()
                        .collect(Collectors.toMap(ValueDto.Builder::getName, Function.identity()));
        for (final var entry : queryParams.entrySet()) {
            final var filterDef = filterDefintions.get(entry.getKey());
            LOG.debug("filterDef: {}", filterDef);
            if (filterDef != null) {
                final Object val = switch (filterDef.getType()) {
                    case DATE: {
                        yield LocalDate.parse(entry.getValue().get(0));
                    }
                    case PICKLIST: {
                        yield evalPickListValue(provider, entry.getKey(), entry.getValue());
                    }
                    case AUTOCOMPLETE: {
                        yield evalAutocompleteValue(provider, entry.getKey(), entry.getValue());
                    }
                    case CHECKBOX: {
                        yield entry.getValue();
                    }
                    default:
                        yield entry.getValue().get(0);
                };
                ret.put(entry.getKey(), val);
            } else {
                ret.put(entry.getKey(), entry.getValue().get(0));
            }
        }

        for (final var filterDef : filterDefintions.entrySet()) {
            if (!ret.containsKey(filterDef.getKey())) {
                final var defaultValue = evalDefaultValue4Key(provider, filterDef.getKey());
                if (defaultValue != null) {
                    ret.put(filterDef.getKey(), defaultValue);
                }
            }
        }
        LOG.debug("==> {}", ret);
        return ret;
    }

    protected Object evalDefaultValue4Key(final IFilteredReportProvider provider,
                                          final String key)
    {
        return provider.evalDefaultValue4Key(key);
    }

    protected Object evalPickListValue(final IFilteredReportProvider provider,
                                       final String key,
                                       final List<String> values)
    {
        return provider.evalFilterValue4Key(key, values);
    }

    protected Object evalAutocompleteValue(final IFilteredReportProvider provider,
                                           final String key,
                                           final List<String> values)
    {
        LOG.debug("evalAutocompleteValue: {} - {}", key, values);
        return provider.evalFilterValue4Key(key, values);
    }

    protected IFilteredReportProvider evalProvider(final String moduleId)
        throws CacheReloadException
    {
        IFilteredReportProvider provider = null;
        final var module = Module.get(UUID.fromString(moduleId));
        final var className = module.getProperty("FilteredReport");
        try {
            provider = (IFilteredReportProvider) Class.forName(className).getConstructor().newInstance();
        } catch (InstantiationException | IllegalAccessException | IllegalArgumentException | InvocationTargetException
                        | NoSuchMethodException | SecurityException | ClassNotFoundException e) {
            LOG.error("Catched", e);
        }
        LOG.debug("Evaluated FilteredReportProvider for: {} - {}", moduleId, provider.getClass().getCanonicalName());
        return provider;
    }

    @Path("/{id}/autocomplete/{fieldName}")
    @POST
    @Produces({ MediaType.APPLICATION_JSON })
    public Response autocomplete(@PathParam("id") final String moduleId,
                                 @PathParam("fieldName") final String fieldName,
                                 final PayloadDto payloadDto)
        throws EFapsException
    {
        final var provider = evalProvider(moduleId);
        final var dto = provider.autocomplete(fieldName, (String) payloadDto.getValues().get("query"));
        return Response.ok(dto).build();
    }
}
