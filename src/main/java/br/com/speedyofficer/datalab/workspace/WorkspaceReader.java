package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.catalog.PositionalVariants;
import br.com.speedyofficer.datalab.catalog.Record13Layouts;
import br.com.speedyofficer.datalab.catalog.RenewalDetails;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Field;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.File;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Part;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Slot;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.decode;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.error;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.flatten;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.lines;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.pad;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.stripBom;
import static br.com.speedyofficer.datalab.workspace.WorkspaceFields.editable;
import static br.com.speedyofficer.datalab.workspace.WorkspaceFields.normal;

final class WorkspaceReader {

    private final Catalog catalog;

    WorkspaceReader(Catalog catalog) {
        this.catalog = catalog;
    }

    List<Part> read(File file, String hint) {
        String text = decode(file);
        if (file.format().equals("BATCH")) {
            return batch(file, text);
        }
        Part p = new Part();
        p.id = file.id() + "-conteudo";
        p.file = file.id();
        try {
            if (file.format().equals("JSON")) {
                JsonNode root = Catalog.JSON.readTree(stripBom(text));
                json(file, root, "", p);
            } else if (file.format().equals("XML")) {
                Document doc = ExportContracts.parse(stripBom(text));
                var products = doc.getElementsByTagName("PRODUTO");
                if (products.getLength() > 1) {
                    var all = new ArrayList<Element>();
                    flatten(doc.getDocumentElement(), all);
                    var split = new ArrayList<Part>();
                    for (int i = 0; i < products.getLength(); i++) {
                        Element product = (Element) products.item(i);
                        Part child = new Part();
                        child.file = file.id();
                        int position = all.indexOf(product);
                        child.id = file.id() + "-produto-" + position;
                        xml(file, product, "", child, new int[] { position });
                        split.add(child);
                    }
                    return split;
                }
                int[] index = { 0 };
                xml(file, doc.getDocumentElement(), "", p, index);
            } else if (file.format().equals("TEXT")) {
                Field field = new Field(file.id() + ":texto", "Texto", "texto", "texto", text, "text", true, 0);
                p.slots.add(new Slot(field, file.id(), -1, null, -1, null));
            }
        } catch (Exception e) {
            throw error("Nao foi possivel ler os campos do arquivo " + file.id());
        }
        return List.of(p);
    }

    private void json(File f, JsonNode node, String pointer, Part part) {
        if (node.isObject()) {
            node.fields()
                    .forEachRemaining(e -> json(f, e.getValue(),
                            pointer + "/" + e.getKey().replace("~", "~0").replace("/", "~1"), part));
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                json(f, node.get(i), pointer + "/" + i, part);
            }
        } else {
            String name = pointer.substring(pointer.lastIndexOf('/') + 1).replace("~1", "/").replace("~0", "~");
            String type = node.isBoolean() ? "boolean"
                    : node.isNumber() ? node.isIntegralNumber() ? "number" : "decimal" : "text";
            Field field = field(f, pointer, name, node.isNull() ? "" : node.asText(), type, 0,
                    node.isNull() ? false : editable(name));
            part.slots.add(new Slot(field, f.id(), -1, pointer, -1, node));
        }
    }

    private void xml(File f, Element element, String path, Part part, int[] counter) {
        int index = counter[0]++;
        String name = element.getLocalName() == null ? element.getTagName() : element.getLocalName();
        String next = path + "/" + name + "[" + index + "]";
        boolean children = false;
        for (Node n = element.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element child) {
                children = true;
                xml(f, child, next, part, counter);
            }
        }
        if (!children) {
            String content = element.getTextContent();
            if (Set.of("xmlEntrada", "xmlSaida", "return", "resultado").contains(name)
                    && content.stripLeading().startsWith("<")) {
                try {
                    Document nested = ExportContracts.parse(content);
                    Part inner = new Part();
                    xml(f, nested.getDocumentElement(), next, inner, new int[] { 0 });
                    for (Slot slot : inner.slots) {
                        part.slots.add(new Slot(slot.field(), f.id(), -1, "xml:" + slot.xmlIndex(), index, null));
                    }
                    return;
                } catch (Exception ignored) {
                }
            }
            Field field = field(f, next, name, content, "text", 0,
                    editable(name) && !Set.of("xmlEntrada", "xmlSaida").contains(name));
            part.slots.add(new Slot(field, f.id(), -1, null, index, null));
        }
    }

    private List<Part> batch(File file, String text) {
        JsonNode layout = catalog.layout(file.layout());
        List<String> lines = lines(text);
        var parts = new ArrayList<Part>();
        Part current = null;
        int boundary = 0;
        boolean automaticRenewal = RenewalDetails.automatic(file.layout());
        boolean rawRenewal = RenewalDetails.supports(file.layout()) || automaticRenewal;
        boolean proposals = file.layout().equals("santander-emissao-propostas") || file.layout().endsWith("-TProcesso")
                || file.layout().contains("5177Apolice");
        String root = file.layout().endsWith("RenovacaoAutomatica") ? "02"
                : file.layout().endsWith("PropostasRecusadas") ? "CE"
                        : proposals ? "05"
                                : file.layout().endsWith("Parcela") ? "P2"
                                        : file.layout().endsWith("Comissao") ? "C4" : "CT";
        boolean clBoundary = lines.stream().anyMatch(l -> stripBom(l).startsWith("CL"));
        Map<String, String> persons = Record13Layouts.supports(file.layout()) ? Record13Layouts.originalTypes(text)
                : Map.of();
        for (int lineIndex = 0; lineIndex < lines.size(); lineIndex++) {
            String line = stripBom(lines.get(lineIndex)),
                    code = automaticRenewal ? RenewalDetails.code(file.layout(), line)
                            : rawRenewal ? "" : line.length() < 2 ? "" : line.substring(0, 2);
            if (line.isBlank() || PositionalVariants.literalMarker(file.layout(), line)) {
                continue;
            }
            if (Set.of("HE", "01", "00", "TR", "99").contains(code)) {
                continue;
            }
            boolean additionalRoot = clBoundary && code.equals(root) && current != null
                    && current.slots.stream().anyMatch(s -> s.field().path().contains("." + root + "."));
            if (current == null || rawRenewal || code.equals(clBoundary ? "CL" : root) || additionalRoot
                    || file.layout().endsWith("ParcelaComissao") && Set.of("05", "15").contains(code)) {
                Part prior = current;
                current = new Part();
                current.file = file.id();
                current.record = code;
                current.id = file.id() + "-registro-" + (++boundary);
                if (additionalRoot) {
                    for (Slot s : prior.slots) {
                        if (s.field().path().contains(".CL.")) {
                            current.slots.add(s);
                            current.lines.add(s.line());
                        }
                    }
                }
                parts.add(current);
            }
            current.lines.add(lineIndex);
            JsonNode record = null;
            for (JsonNode r : layout.path("registros")) {
                if (r.path("codigo").asText().equals(code)) {
                    record = r;
                }
            }
            if (record == null) {
                continue;
            }
            record = code.equals("13") && Record13Layouts.supports(file.layout())
                    ? Record13Layouts.view(file.layout(), persons.getOrDefault(line.substring(2, 14), "UNKNOWN"), line)
                    : PositionalVariants.record(file.layout(), record, line);
            for (JsonNode def : record.path("campos")) {
                int start = def.path("inicio").asInt() - 1, end = def.path("fim").asInt();
                if (end > line.length()) {
                    continue;
                }
                String name = def.path("nome").asText(),
                        path = "linha[" + (lineIndex + 1) + "]." + code + "." + name + "@" + (start + 1) + "-" + end;
                String kind = def.path("tipo").asText();
                Field field = field(file, path, name, line.substring(start, end).strip(),
                        kind.equals("NUMERO") ? "number"
                                : kind.equals("DECIMAL") ? "decimal" : kind.equals("DATA") ? "date" : "text",
                        end - start, editable(name));
                current.slots.add(new Slot(field, file.id(), lineIndex, null, -1, def));
            }
        }
        if (parts.isEmpty()) {
            Part p = new Part();
            p.file = file.id();
            p.id = file.id() + "-conteudo";
            parts.add(p);
        }
        return parts;
    }

    private Field field(File f, String path, String name, String value, String type, int width, boolean editable) {
        String label = WorkspaceFieldPresentation.label(name);
        if (quotationDocument(f, path, name)) {
            label = "Número do documento da cotação";
        }
        return new Field(f.id() + ":" + path, label, name, path, value, type,
                editable && WorkspaceFieldPresentation.editable(name), width);
    }

    private static boolean quotationDocument(File file, String path, String name) {
        return name.equals("NumeroDocumento")
                && (Set.of("CotacaoRequest", "ACHDI-CotacaoRequest").contains(String.valueOf(file.contract()))
                        && path.equals("/NumeroDocumento")
                        || file.contract() != null && file.contract().equals("SA-HDI-Request")
                                && path.equals("/Documento/NumeroDocumento"));
    }

    void identify(Part p, File f, String hint) {
        String contract = f.contract() == null ? "" : f.contract(), layout = f.layout() == null ? "" : f.layout();
        p.product = layout.startsWith("SA-") || layout.equals("santander-emissao-propostas")
                || layout.startsWith("hdi-") ? "SA"
                        : layout.contains("-") ? layout.substring(0, layout.indexOf('-'))
                                : contract.startsWith("SA-") ? "SA" : contract.startsWith("ACHDI-") ? "ACHDI" : "";
        String branch = value(p, "sucursal", "codigosucursal", "codigodasucursal", "propostaapolicesucursal"),
                portfolio = value(p, "carteira", "propostaapolicecarteira");
        String policy = value(p, "apolice", "numeroapolice", "numerodaapolice", "propostaapolicenumero", "cdapolice");
        p.proposal = normalize(value(p, "numeroproposta", "numerodaproposta", "codigodaproposta", "proposta",
                "propostanumero", "propostaapolicenumeropropostaseguradora"));
        if (p.proposal.matches("0+")) {
            p.proposal = "";
        }
        p.policy = fullPolicy(policy, branch, portfolio);
        String previousBranch = value(p, "propostaapoliceanteriorsucursal"),
                previousPortfolio = value(p, "propostaapoliceanteriorcarteira");
        p.previous = fullPolicy(previousPolicyValue(p), previousBranch.isBlank() ? branch : previousBranch,
                previousPortfolio.isBlank() ? portfolio : previousPortfolio);
        p.endorsement = normalize(value(p, "numeroendosso", "numerodeendosso", "endosso"));
        reference(p, "QUOTE_AC", value(p, "numerocotacaoautocompara"));
        reference(p, "QUOTE_VC", value(p, "numerocotacaovc"));
        reference(p, "CALC_AC", value(p, "numerocalculoautocompara", "numerocalculo"));
        reference(p, "PROPOSAL_AC", value(p, "numeropropostaautocompara"));
        if (p.proposal.isBlank() && p.references.containsKey("PROPOSAL_AC")) {
            p.proposal = p.references.get("PROPOSAL_AC");
            p.proposalKind = "AC";
        }
        String insurer = normalize(value(p, "codigoseguradora", "codigodaseguradora", "seguradora", "susep"));
        boolean acRequest = fileAcContract(contract);
        String detected = acRequest ? switch (insurer) {
            case "142" -> "ACSA";
            case "2" -> "ACAllianz";
            case "46" -> "ACHDI";
            case "107" -> "ACZurich";
            default -> "";
        } : switch (insurer) {
            case "142", "1589" -> hint != null && hint.equals("ACSA") ? "ACSA" : "SA";
            case "5177" -> "ACAllianz";
            case "6572" -> "ACHDI";
            case "6203" -> "ACZurich";
            default -> "";
        };
        if (acRequest) {
            p.product = !detected.isBlank() ? detected
                    : hint != null && Set.of("ACSA", "ACAllianz", "ACHDI", "ACZurich").contains(hint) ? hint : "";
        } else if (p.product.isBlank()) {
            p.product = !detected.isBlank() ? detected : hint == null ? "" : hint;
        }
        if (f.format().equals("BATCH")) {
            if (layout.endsWith("-TProcessoRenovacao")) {
                p.movement = "RENOVACAO";
            } else if (layout.endsWith("-TProcesso") || layout.equals("santander-emissao-propostas")) {
                p.movement = "EMISSAO";
            } else if (layout.endsWith("RenovacaoAutomatica")) {
                p.movement = "RENOVACAO";
            } else if (layout.endsWith("PropostasRecusadas")) {
                p.movement = "RECUSA";
            } else if (layout.endsWith("ParcelaComissao")) {
                p.movement = "PARCELA_COMISSAO";
            } else if (layout.endsWith("Parcela")) {
                p.movement = "PARCELA";
            } else if (layout.endsWith("Comissao")) {
                p.movement = "COMISSAO";
            } else {
                String type = normalize(value(p, "codigodotipodecontrato", "tipocontrato", "codigooperacaoorigem"));
                p.movement = p.product.equals("SA") ? switch (type) {
                    case "1" -> "EMISSAO";
                    case "2" -> "RENOVACAO";
                    case "3", "6" -> "ENDOSSO";
                    case "5" -> "CANCELAMENTO";
                    default -> "ARQUIVO";
                } : switch (type) {
                    case "1" -> "EMISSAO";
                    case "4" -> "ENDOSSO";
                    case "12" -> "CANCELAMENTO";
                    case "15" -> "RENOVACAO";
                    default -> "ARQUIVO";
                };
            }
            var fields = new LinkedHashMap<String, String>();
            for (Slot s : p.slots) {
                fields.putIfAbsent(s.field().name(), s.field().value());
            }
            p.movement = WorkspaceMovementRules.batch(p.product, layout, p.record, fields);
        } else if (contract.contains("Response") || contract.contains("Retorno") || contract.contains("Modelo")) {
            p.movement = "RESPOSTA";
        } else if (contract.equals("SA-HDI-Request")) {
            p.movement = "COTACAO";
        } else if (contract.contains("Cotacao") || contract.contains("CalcularCotacao")
                || contract.contains("Oferta")) {
            p.movement = "COTACAO";
        } else if (contract.contains("Proposta") || contract.contains("ConfProposta")
                || p.slots.stream().anyMatch(s -> s.field().path().contains("registro05"))) {
            p.movement = "EMISSAO";
        } else if (contract.contains("Crivo")) {
            p.movement = "CRIVO";
        } else if (contract.contains("Vistoria")) {
            p.movement = "VISTORIA";
        }
    }

    private static String value(Part p, String... names) {
        Set<String> wanted = Set.of(names);
        return p.slots.stream()
                .filter(s -> wanted.contains(normal(s.field().name())) && !s.field().value().isBlank())
                .sorted(Comparator.comparingInt(
                        s -> s.field().path().contains(".CT.") || s.field().path().contains(".05.") ? 0 : 1))
                .map(s -> s.field().value())
                .findFirst()
                .orElse("");
    }

    private static String previousPolicyValue(Part p) {
        // CT's full previous-policy reference is authoritative; its earlier short field cannot
        // borrow the renewed policy's branch when the renewal changed branches.
        for (String name : List.of("numeroapoliceanterior", "numerodaapoliceanterior", "propostaapoliceanterior",
                "apoliceanterior", "numapoliceant")) {
            String candidate = value(p, name);
            if (!candidate.isBlank() && !candidate.replaceAll("[.0 ]", "").isEmpty()) {
                return candidate;
            }
        }
        return "";
    }

    private static boolean fileAcContract(String contract) {
        return Set
                .of("CotacaoRequest", "PropostaRequest", "CrivoRequest", "VistoriaRequest", "AC-PropostaRequest",
                        "ACHDI-CotacaoRequest")
                .contains(contract);
    }

    private static String normalize(String value) {
        return value.trim().replaceFirst("^0+(?!$)", "");
    }

    private static void reference(Part p, String kind, String value) {
        if (!value.isBlank()) {
            String normalized = value.strip();
            if (normalized.matches("[0-9]+")) {
                normalized = normalize(normalized);
            }
            if (!normalized.matches("0+")) {
                p.references.put(kind, normalized);
            }
        }
    }

    private static String fullPolicy(String value, String branch, String portfolio) {
        if (value.isBlank() || value.replaceAll("[.0 ]", "").isEmpty()) {
            return "";
        }
        String v = value.replace(".", "").replace(" ", "");
        while (v.length() > 14 && v.startsWith("0")) {
            v = v.substring(1);
        }
        if (v.matches("04\\d{12}")) {
            return v;
        }
        v = normalize(v);
        if (v.matches("\\d{1,6}") && !branch.isBlank() && !portfolio.isBlank()) {
            return "04" + pad(normalize(branch), 3) + pad(normalize(portfolio), 3) + pad(v, 6);
        }
        return v;
    }
}
