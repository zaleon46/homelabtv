"use strict";

// Same-origin management API. No external scripts or HTML interpolation of
// XMLTV data; all names, IDs and descriptions are assigned as plain text.
const statusElement = document.querySelector("#status");
const search = document.querySelector("#search");
const available = document.querySelector("#available");
const mapped = document.querySelector("#mapped");
const refreshButton = document.querySelector("#refresh");
let channels = [];
let mappings = [];

function element(tag, text, className) {
    const node = document.createElement(tag);
    if (text !== undefined && text !== null) node.textContent = text;
    if (className) node.className = className;
    return node;
}

function showStatus(message, error = false) {
    statusElement.textContent = message;
    statusElement.classList.toggle("error", error);
}

async function api(path, options = {}) {
    const headers = new Headers(options.headers);
    if (options.method && options.method !== "GET") {
        headers.set("X-HomelabTV-Admin", "1");
    }
    const response = await fetch(path, { ...options, headers, credentials: "same-origin" });
    if (!response.ok) {
        const body = await response.json().catch(() => ({}));
        throw new Error(typeof body.detail === "string" ? body.detail : "Request failed (" + response.status + ")");
    }
    return response.json();
}

function heading(name, detail, imageUrl) {
    const wrapper = element("div", null, "channel-heading");
    if (imageUrl) {
        // The server supplies same-origin proxy URLs. Never allow an XMLTV
        // URL to make the administrator's browser contact a remote host.
        try {
            const url = new URL(imageUrl, location.origin);
            if (url.origin === location.origin && (url.pathname === "/img" || url.pathname.startsWith("/static/logos/"))) {
                const image = element("img");
                image.src = url.href;
                image.alt = "";
                image.loading = "lazy";
                wrapper.append(image);
            }
        } catch (_) { /* Invalid logo; text still displays. */ }
    }
    const text = element("div");
    text.append(element("strong", name), element("div", detail, "muted"));
    wrapper.append(text);
    return wrapper;
}

function field(form, labelText, name, placeholder, maxLength, required = false) {
    const label = element("label", labelText);
    const input = element("input");
    input.name = name;
    input.type = "text";
    input.placeholder = placeholder;
    input.maxLength = maxLength;
    input.required = required;
    label.append(input);
    form.append(label);
    return input;
}

async function withButton(button, action) {
    button.disabled = true;
    try {
        await action();
    } catch (error) {
        showStatus(error.message, true);
    } finally {
        button.disabled = false;
    }
}

function channelForm(channel) {
    const item = element("li");
    item.append(heading(channel.name || channel.id, [channel.id, channel.source_file].filter(Boolean).join(" · "), channel.icon));
    const existing = mappings.filter(mapping => mapping.xmltv_id === channel.id);
    if (existing.length) {
        item.append(element("p", "Mapped: " + existing.map(mapping => mapping.physical_channel).join(", "), "muted"));
    }
    const form = element("form");
    const physical = field(form, "Physical channel", "physical_channel", "e.g. 6.1", 7, true);
    physical.pattern = "[0-9]{1,3}([.\\-][0-9]{1,3})?";
    field(form, "Override name", "custom_name", "Optional", 256);
    field(form, "Artwork URL", "custom_image", "Allowed HTTPS origin", 2048);
    field(form, "Source label", "xml_source", "Optional", 2048);
    const submit = element("button", "Add or update mapping");
    submit.type = "submit";
    form.append(submit);
    form.addEventListener("submit", event => {
        event.preventDefault();
        const data = new FormData(form);
        const channelNumber = data.get("physical_channel").trim();
        const existingMapping = mappings.find(mapping => mapping.physical_channel === channelNumber);
        if (existingMapping && !window.confirm("Update the mapping for channel " + channelNumber + "?")) return;
        withButton(submit, async () => {
            await api("/api/mappings", {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({
                    physical_channel: channelNumber,
                    xmltv_id: channel.id,
                    custom_name: data.get("custom_name").trim() || null,
                    custom_image: data.get("custom_image").trim() || null,
                    xml_source: data.get("xml_source").trim() || null,
                }),
            });
            await loadData();
            showStatus("Mapping saved for " + channelNumber);
        });
    });
    item.append(form);
    return item;
}

function mappingRow(mapping) {
    const item = element("li");
    const channelNumber = mapping.physical_channel;
    item.append(heading(channelNumber, mapping.xmltv_id, mapping.custom_logo));
    if (mapping.custom_name) item.append(element("div", "Name: " + mapping.custom_name, "muted"));
    if (mapping.custom_image) item.append(element("div", "Artwork override configured", "muted"));
    if (mapping.xml_source) item.append(element("div", "Source: " + mapping.xml_source, "muted"));

    const actions = element("div", null, "actions");
    const label = element("label", "Channel logo");
    const file = element("input");
    file.type = "file";
    file.accept = "image/png,image/jpeg,image/webp,image/gif";
    label.append(file);
    const upload = element("button", "Upload logo");
    upload.type = "button";
    upload.addEventListener("click", () => withButton(upload, async () => {
        if (!file.files.length) throw new Error("Choose a logo first.");
        if (file.files[0].size > 5 * 1024 * 1024) throw new Error("Logo must be at most 5 MiB.");
        const data = new FormData();
        data.append("file", file.files[0]);
        await api("/api/logo/" + encodeURIComponent(channelNumber), { method: "POST", body: data });
        await loadData();
        showStatus("Logo uploaded for " + channelNumber);
    }));

    const remove = element("button", "Delete mapping", "danger");
    remove.type = "button";
    remove.addEventListener("click", () => {
        if (!window.confirm("Remove guide data for channel " + channelNumber + "? The tuner channel will not be deleted.")) return;
        withButton(remove, async () => {
            await api("/api/mappings/" + encodeURIComponent(channelNumber), { method: "DELETE" });
            await loadData();
            showStatus("Mapping removed for " + channelNumber);
        });
    });
    actions.append(label, upload, remove);
    item.append(actions);
    return item;
}

function compareChannels(a, b) {
    const pieces = number => String(number).split(/[.-]/).map(part => parseInt(part, 10) || 0);
    const [majorA, minorA = 0] = pieces(a.physical_channel);
    const [majorB, minorB = 0] = pieces(b.physical_channel);
    return majorA - majorB || minorA - minorB;
}

function renderChannels() {
    const query = search.value.trim().toLowerCase();
    const filtered = channels.filter(channel =>
        [channel.name, channel.id, channel.source_file].some(value => String(value || "").toLowerCase().includes(query))
    );
    available.replaceChildren(...filtered.map(channelForm));
    if (!filtered.length) available.append(element("li", "No XMLTV channels found."));
}

async function loadData() {
    [channels, mappings] = await Promise.all([api("/api/xmltv/channels"), api("/api/mappings")]);
    renderChannels();
    mapped.replaceChildren(...mappings.slice().sort(compareChannels).map(mappingRow));
    if (!mappings.length) mapped.append(element("li", "No channel mappings."));
    showStatus(channels.length + " XMLTV channels · " + mappings.length + " mappings");
}

search.addEventListener("input", renderChannels);
refreshButton.addEventListener("click", () => withButton(refreshButton, loadData));
withButton(refreshButton, loadData);
