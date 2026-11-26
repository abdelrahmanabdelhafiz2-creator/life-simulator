package com.novaris.lifesimulator.service.ai;

import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.novaris.lifesimulator.config.AiProperties;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.ModelListResponse;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.ModelOption;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.PersonalProviderRequest;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.PersonalProviderResponse;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.ProviderDraftRequest;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.ProviderTestResponse;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.Selected;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.StatusResponse;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.SystemProviderRequest;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.SystemProviderResponse;
import com.novaris.lifesimulator.entity.AiSystemSettings;
import com.novaris.lifesimulator.entity.AiUserProviderSettings;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.AiSystemSettingsRepository;
import com.novaris.lifesimulator.repository.AiUserProviderSettingsRepository;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmMessage;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmRequest;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmResponse;
import com.novaris.lifesimulator.service.ai.LlmClient.ModelInfo;
import com.novaris.lifesimulator.service.ai.ProviderConfig.Source;

/**
 * Owns both provider configuration areas.
 *
 * <ul>
 * <li><b>System provider</b>: defaults from the environment ({@link AiProperties}); an administrator (an e-mail listed
 * in {@code lifesimulator.ai.admin-emails}) may override it. Regular users see only provider, model and availability.</li>
 * <li><b>Personal provider</b>: per account, optional, API key encrypted with {@link SecretCipher} and bound to the
 * account. The account chooses between SYSTEM and PERSONAL, and a fallback policy that never switches silently.</li>
 * </ul>
 * Neither area can change the other. No method returns an API key.
 */
@Service
public class AiSettingsService {

	public static final String DEFAULT_GEMINI_MODEL = "gemini-3.5-flash";
	static final String SYSTEM_CONTEXT = "system";

	private final AiProperties properties;
	private final AiSystemSettingsRepository systemRepository;
	private final AiUserProviderSettingsRepository userRepository;
	private final SecretCipher cipher;
	private final BaseUrlValidator urlValidator;
	private final CurrentUserService currentUser;
	private final ProviderHealth health;
	private final AiUsageLimiter limiter;
	private final Map<Protocol, LlmClient> clients = new EnumMap<>(Protocol.class);

	public AiSettingsService(AiProperties properties, AiSystemSettingsRepository systemRepository,
			AiUserProviderSettingsRepository userRepository, SecretCipher cipher, BaseUrlValidator urlValidator,
			CurrentUserService currentUser, ProviderHealth health, AiUsageLimiter limiter, List<LlmClient> clientList) {
		this.limiter = limiter;
		this.properties = properties;
		this.systemRepository = systemRepository;
		this.userRepository = userRepository;
		this.cipher = cipher;
		this.urlValidator = urlValidator;
		this.currentUser = currentUser;
		this.health = health;
		for (LlmClient client : clientList) {
			clients.put(client.protocol(), client);
		}
	}

	/* ---------- effective configuration ---------- */

	/** What the signed-in user is routed to, and what a failure may fall back to. */
	public record Selection(Source source, ProviderConfig config, String problem, String fallbackPolicy,
			ProviderConfig system) {
	}

	public LlmClient clientFor(ProviderConfig config) {
		LlmClient client = clients.get(config.protocol());
		if (client == null) {
			throw new LlmException(LlmException.Failure.NOT_CONFIGURED, "No adapter exists for protocol " + config.protocol() + ".");
		}
		return client;
	}

	/** The system provider as the platform currently defines it, or empty when it is unusable. */
	@Transactional(readOnly = true)
	public Optional<ProviderConfig> systemConfig() {
		ProviderConfig config = buildSystemConfig();
		return !systemKeyUnreadable() && isUsableSystem(config) ? Optional.of(config) : Optional.empty();
	}

	/** One line describing the effective system provider for the start-up log. Never contains a key. */
	@Transactional(readOnly = true)
	public String systemSummaryForLog() {
		ProviderConfig config = buildSystemConfig();
		boolean keyLost = systemKeyUnreadable();
		boolean usable = !keyLost && isUsableSystem(config);
		String host;
		try {
			host = java.net.URI.create(config.baseUrl()).getHost();
		}
		catch (RuntimeException e) {
			host = "(invalid address)";
		}
		return "type=" + config.type() + " model=" + (config.hasModel() ? config.model() : "(none)") + " host=" + host
				+ " keyPresent=" + config.hasApiKey() + " usable=" + usable
				+ (usable ? "" : " problem=\"" + (keyLost ? "stored key cannot be decrypted" : describeUnusable(config, "The system AI provider")) + "\"");
	}

	@Transactional(readOnly = true)
	public Selection selection(UUID userId) {
		ProviderConfig system = buildSystemConfig();
		String systemProblem = null;
		if (systemKeyUnreadable()) {
			systemProblem = "The stored system API key cannot be decrypted (the server key changed). An administrator must enter it again.";
			system = null;
		}
		else if (!isUsableSystem(system)) {
			systemProblem = describeUnusable(system, "The system AI provider");
			system = null;
		}
		AiUserProviderSettings row = userRepository.findById(userId).orElse(null);
		String fallback = row == null ? "NONE" : row.getFallbackPolicy();
		if (row == null || !"PERSONAL".equals(row.getProviderMode())) {
			return new Selection(Source.SYSTEM, system, system == null ? systemProblem : null, fallback, system);
		}
		if (unreadable(row.getApiKeyEncrypted(), personalContext(userId))) {
			// A stored credential that cannot be read is a configuration problem, never a reason to call without it.
			return new Selection(Source.PERSONAL, null,
					"Your stored API key cannot be decrypted (the server key changed). Enter it again in your AI provider settings.", fallback, system);
		}
		ProviderConfig personal = buildPersonalConfig(userId, row);
		if (isUsable(personal)) {
			return new Selection(Source.PERSONAL, personal, null, fallback, system);
		}
		return new Selection(Source.PERSONAL, null, describeUnusable(personal, "Your personal AI provider"), fallback, system);
	}

	private boolean systemKeyUnreadable() {
		return systemRepository.findById(AiSystemSettings.SINGLETON_ID).map(r -> unreadable(r.getApiKeyEncrypted(), SYSTEM_CONTEXT)).orElse(false);
	}

	private boolean unreadable(String stored, String context) {
		if (stored == null) {
			return false;
		}
		try {
			cipher.decrypt(stored, context);
			return false;
		}
		catch (LlmException e) {
			return true;
		}
	}

	private String decryptOrNull(String stored, String context) {
		try {
			return stored == null ? null : cipher.decrypt(stored, context);
		}
		catch (LlmException e) {
			return null;
		}
	}

	private ProviderConfig buildSystemConfig() {
		AiSystemSettings row = systemRepository.findById(AiSystemSettings.SINGLETON_ID).orElse(null);
		if (row != null) {
			ProviderType type = ProviderType.parse(row.getProviderType());
			String key = decryptOrNull(row.getApiKeyEncrypted(), SYSTEM_CONTEXT);
			return new ProviderConfig(Source.SYSTEM, type, type.protocol(), orDefault(row.getBaseUrl(), type.defaultBaseUrl()),
					key, orDefault(row.getModel(), defaultModel(type)), Duration.ofSeconds(row.getTimeoutSeconds()));
		}
		if (unknownEnvironmentProvider()) {
			// A mistyped provider name must never quietly select another provider. The system provider is reported as not
			// configured (with the reason) and no request is sent anywhere until the operator fixes the setting.
			ProviderType shape = ProviderType.GEMINI;
			return new ProviderConfig(Source.SYSTEM, shape, shape.protocol(), shape.defaultBaseUrl(), null, "",
					Duration.ofSeconds(properties.getTimeoutSeconds()));
		}
		ProviderType type = environmentSystemType();
		if (type == ProviderType.OPENROUTER) {
			// The approved system model is fixed by OPENROUTER_MODEL; there is no automatic model choice or routing.
			String openrouterModel = properties.getOpenrouterModel();
			if ("recursive/flint-v1.0:free".equalsIgnoreCase(openrouterModel)) {
				openrouterModel = null;
			}
			return new ProviderConfig(Source.SYSTEM, type, type.protocol(),
					firstNonBlank(properties.getOpenrouterBaseUrl(), firstNonBlank(properties.getBaseUrl(), type.defaultBaseUrl())),
					blankToNull(firstNonBlank(properties.getOpenrouterApiKey(), properties.getApiKey())),
					firstNonBlank(openrouterModel, firstNonBlank(properties.getModel(), AiProperties.DEFAULT_OPENROUTER_MODEL)),
					Duration.ofSeconds(properties.getOpenrouterTimeoutSeconds()));
		}
		String key = type == ProviderType.GEMINI
				? firstNonBlank(properties.getGeminiApiKey(), properties.getApiKey())
				: properties.getApiKey();
		return new ProviderConfig(Source.SYSTEM, type, type.protocol(), orDefault(properties.getBaseUrl(), type.defaultBaseUrl()),
				blankToNull(key), orDefault(properties.getModel(), defaultModel(type)),
				Duration.ofSeconds(properties.getTimeoutSeconds()));
	}

	/** OPENROUTER when the operator supplied an OpenRouter key and chose nothing else; otherwise what the operator chose (default GEMINI). */
	private ProviderType environmentSystemType() {
		String configured = properties.getProvider();
		if (configured != null && !configured.isBlank()) {
			return ProviderType.parse(configured); // a value that does not parse is handled before this point (unknownEnvironmentProvider)
		}
		return properties.getOpenrouterApiKey() != null && !properties.getOpenrouterApiKey().isBlank() ? ProviderType.OPENROUTER : ProviderType.GEMINI;
	}

	/** True when LIFESIMULATOR_AI_PROVIDER is set to something that is not a provider type of this server (a typo). */
	private boolean unknownEnvironmentProvider() {
		String configured = properties.getProvider();
		return configured != null && !configured.isBlank() && parseOr(configured, null) == null;
	}

	/** A model id that makes OpenRouter choose between models (openrouter/free, openrouter/auto, ...). The system provider must use one fixed model. */
	static boolean isModelRouter(String model) {
		return model != null && model.trim().toLowerCase(java.util.Locale.ROOT).startsWith("openrouter/");
	}

	/** The system provider is usable when it is a complete configuration and does not route between models. */
	static boolean isUsableSystem(ProviderConfig config) {
		return isUsable(config) && !(config.type() == ProviderType.OPENROUTER && isModelRouter(config.model()));
	}

	private ProviderConfig buildPersonalConfig(UUID userId, AiUserProviderSettings row) {
		if (row.getProviderType() == null) {
			return null;
		}
		ProviderType type = ProviderType.parse(row.getProviderType());
		String key = decryptOrNull(row.getApiKeyEncrypted(), personalContext(userId));
		return new ProviderConfig(Source.PERSONAL, type, type.protocol(), orDefault(row.getBaseUrl(), type.defaultBaseUrl()),
				key, orDefault(row.getModel(), defaultModel(type)), Duration.ofSeconds(row.getTimeoutSeconds()));
	}

	/** Ready to call: a model (LM Studio may pick one from the server) and a key where the provider needs one. */
	static boolean isUsable(ProviderConfig config) {
		if (config == null) {
			return false;
		}
		boolean modelOk = config.hasModel() || config.type() == ProviderType.LM_STUDIO;
		boolean keyOk = !config.type().requiresApiKey() || config.hasApiKey();
		return modelOk && keyOk;
	}

	private String describeUnusable(ProviderConfig config, String who) {
		if (config == null) {
			return who + " is not configured.";
		}
		if (config.source() == Source.SYSTEM && unknownEnvironmentProvider()
				&& systemRepository.findById(AiSystemSettings.SINGLETON_ID).isEmpty()) {
			return who + " is not configured: LIFESIMULATOR_AI_PROVIDER is not one of OPENROUTER, GEMINI, LM_STUDIO or OPENAI_COMPATIBLE. "
					+ "No other provider is used in its place.";
		}
		if (config.type().requiresApiKey() && !config.hasApiKey()) {
			return who + " needs an API key and none is available.";
		}
		if (config.type() == ProviderType.OPENROUTER && isModelRouter(config.model()) && config.source() == Source.SYSTEM) {
			return who + " is set to \"" + config.model() + "\", which chooses between models. A fixed model id is required.";
		}
		return who + " has no model selected.";
	}

	/* ---------- status for the signed-in user ---------- */

	@Transactional(readOnly = true)
	public StatusResponse status() {
		User user = currentUser.requireUser();
		Selection selection = selection(user.getId());
		boolean personalConfigured = userRepository.findById(user.getId())
				.map(r -> !unreadable(r.getApiKeyEncrypted(), personalContext(user.getId())) && isUsable(buildPersonalConfig(user.getId(), r))).orElse(false);
		Selected selected;
		String message;
		if (selection.config() == null) {
			selected = new Selected(selection.source().name(), null, null, null, "NOT_CONFIGURED", selection.problem());
			message = selection.problem();
		}
		else {
			ProviderConfig c = selection.config();
			ProviderHealth.Entry entry = health.get(c, healthScope(selection.source(), user.getId()));
			selected = new Selected(selection.source().name(), c.type().name(), c.protocol().name(), c.model(),
					entry.state().name(), entry.message());
			message = selection.source() == Source.PERSONAL
					? "Using your personal AI provider."
					: "Using the platform's AI provider.";
		}
		return new StatusResponse(selected, selection.fallbackPolicy(), selection.system() != null, personalConfigured,
				cipher.isAvailable(), properties.isAdmin(user.getEmail()), message);
	}

	/* ---------- system provider (administrator) ---------- */

	@Transactional(readOnly = true)
	public SystemProviderResponse systemProvider() {
		User user = currentUser.requireUser();
		boolean admin = properties.isAdmin(user.getEmail());
		AiSystemSettings row = systemRepository.findById(AiSystemSettings.SINGLETON_ID).orElse(null);
		ProviderConfig config = buildSystemConfig();
		boolean keyLost = systemKeyUnreadable();
		boolean usable = !keyLost && isUsableSystem(config);
		ProviderHealth.Entry entry = health.get(config, healthScope(Source.SYSTEM, null));
		String state = !usable ? "NOT_CONFIGURED" : entry.state().name();
		String message = keyLost ? "The stored system API key cannot be decrypted (the server key changed). Enter it again."
				: !usable ? describeUnusable(config, "The system AI provider") : entry.message();
		return new SystemProviderResponse(admin, row == null ? "ENVIRONMENT" : "ADMINISTRATOR", usable,
				config.type().name(), config.protocol().name(), config.model(), state, message,
				admin ? config.baseUrl() : null, admin ? (int) config.timeout().toSeconds() : null,
				admin ? config.hasApiKey() : null, cipher.isAvailable());
	}

	@Transactional
	public SystemProviderResponse updateSystem(SystemProviderRequest request) {
		User user = requireAdmin();
		ProviderType type = parseType(request.providerType());
		String baseUrl = validateUrl(orDefault(request.baseUrl(), type.defaultBaseUrl()));
		if (type == ProviderType.OPENROUTER && isModelRouter(request.model())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "ROUTER_MODEL_NOT_ALLOWED",
					"The system provider must use one fixed model. \"" + request.model().trim() + "\" chooses between models.");
		}
		AiSystemSettings row = systemRepository.findById(AiSystemSettings.SINGLETON_ID).orElseGet(AiSystemSettings::new);
		row.setProviderType(type.name());
		row.setProtocol(type.protocol().name());
		row.setBaseUrl(baseUrl);
		row.setModel(blankToNull(request.model()));
		row.setTimeoutSeconds(request.timeoutSeconds() == null ? row.getTimeoutSeconds() : request.timeoutSeconds());
		if (Boolean.TRUE.equals(request.clearApiKey())) {
			row.setApiKeyEncrypted(null);
		}
		else if (request.apiKey() != null && !request.apiKey().isBlank()) {
			row.setApiKeyEncrypted(encryptOrFail(request.apiKey().trim(), SYSTEM_CONTEXT));
		}
		row.setUpdatedByUserId(user.getId());
		systemRepository.save(row);
		return systemProvider();
	}

	/** Removes the administrator override; the environment defaults apply again. */
	@Transactional
	public SystemProviderResponse resetSystem() {
		requireAdmin();
		systemRepository.deleteById(AiSystemSettings.SINGLETON_ID);
		systemRepository.flush();
		return systemProvider();
	}

	/** Not transactional on purpose: it calls the provider and must not hold a database connection meanwhile. */
	public ProviderTestResponse testSystem(ProviderDraftRequest draft) {
		requireAdmin();
		return runTest(draftConfig(Source.SYSTEM, draft, buildSystemConfig()), healthScope(Source.SYSTEM, null));
	}

	public ModelListResponse systemModels(ProviderDraftRequest draft) {
		requireAdmin();
		return runList(draftConfig(Source.SYSTEM, draft, buildSystemConfig()));
	}

	/* ---------- personal provider (the signed-in account) ---------- */

	@Transactional(readOnly = true)
	public PersonalProviderResponse personalProvider() {
		UUID userId = currentUser.requireUserId();
		AiUserProviderSettings row = userRepository.findById(userId).orElse(null);
		if (row == null) {
			return new PersonalProviderResponse("SYSTEM", "NONE", false, null, null, null, null, false, 60,
					"NOT_CONFIGURED", "No personal provider is configured.", cipher.isAvailable());
		}
		ProviderConfig config = buildPersonalConfig(userId, row);
		boolean keyLost = unreadable(row.getApiKeyEncrypted(), personalContext(userId));
		boolean usable = !keyLost && isUsable(config);
		String state;
		String message;
		if (keyLost) {
			state = "NOT_CONFIGURED";
			message = "Your stored API key cannot be decrypted (the server key changed). Enter it again.";
		}
		else if (config == null) {
			state = "NOT_CONFIGURED";
			message = "No personal provider is configured.";
		}
		else if (!usable) {
			state = "NOT_CONFIGURED";
			message = describeUnusable(config, "Your personal AI provider");
		}
		else {
			ProviderHealth.Entry entry = health.get(config, healthScope(Source.PERSONAL, userId));
			state = entry.state().name();
			message = entry.message();
		}
		return new PersonalProviderResponse(row.getProviderMode(), row.getFallbackPolicy(), usable, row.getProviderType(),
				row.getProtocol(), row.getBaseUrl(), row.getModel(), row.getApiKeyEncrypted() != null,
				row.getTimeoutSeconds(), state, message, cipher.isAvailable());
	}

	@Transactional
	public PersonalProviderResponse updatePersonal(PersonalProviderRequest request) {
		UUID userId = currentUser.requireUserId();
		String mode = request.providerMode().trim().toUpperCase(java.util.Locale.ROOT);
		if (!mode.equals("SYSTEM") && !mode.equals("PERSONAL")) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PROVIDER_MODE", "Provider mode must be SYSTEM or PERSONAL.");
		}
		String fallback = request.fallbackPolicy() == null || request.fallbackPolicy().isBlank()
				? null : request.fallbackPolicy().trim().toUpperCase(java.util.Locale.ROOT);
		if (fallback != null && !fallback.equals("NONE") && !fallback.equals("SYSTEM")) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FALLBACK_POLICY", "Fallback policy must be NONE or SYSTEM.");
		}
		AiUserProviderSettings row = userRepository.findById(userId).orElseGet(() -> {
			AiUserProviderSettings fresh = new AiUserProviderSettings();
			fresh.setUserId(userId);
			return fresh;
		});
		boolean typeGiven = request.providerType() != null && !request.providerType().isBlank();
		boolean addressChanged = false;
		if (typeGiven) {
			ProviderType type = parseType(request.providerType());
			String wantedUrl = orDefault(request.baseUrl(), type.defaultBaseUrl());
			boolean urlUnchanged = type.name().equals(row.getProviderType()) && wantedUrl.equals(row.getBaseUrl());
			addressChanged = row.getProviderType() != null && !urlUnchanged;
			// Switching back to the platform provider must not be blocked by an address that is not going to be used. A
			// changed address is still checked, and every address is checked again before each call.
			row.setBaseUrl(mode.equals("PERSONAL") || !urlUnchanged ? validateUrl(wantedUrl) : row.getBaseUrl());
			row.setProviderType(type.name());
			row.setProtocol(type.protocol().name());
			row.setModel(blankToNull(request.model()));
		}
		else if (mode.equals("PERSONAL")) {
			if (row.getProviderType() == null) {
				throw new ApiException(HttpStatus.BAD_REQUEST, "PROVIDER_TYPE_REQUIRED",
						"Choose a provider type before selecting your personal provider.");
			}
			// Choosing the custom provider makes its saved address the one that is used, so it is checked now (and again before every call).
			if (row.getBaseUrl() != null) {
				validateUrl(row.getBaseUrl());
			}
		}
		if (request.timeoutSeconds() != null) {
			row.setTimeoutSeconds(request.timeoutSeconds());
		}
		if (Boolean.TRUE.equals(request.clearApiKey())) {
			row.setApiKeyEncrypted(null);
		}
		else if (request.apiKey() != null && !request.apiKey().isBlank()) {
			row.setApiKeyEncrypted(encryptOrFail(request.apiKey().trim(), personalContext(userId)));
		}
		else if (addressChanged) {
			// A key saved for one provider address must never be sent to another one the owner has just typed in
			// (the same rule the connection test follows). The owner enters the key for the new address.
			row.setApiKeyEncrypted(null);
		}
		row.setProviderMode(mode);
		if (fallback != null) {
			row.setFallbackPolicy(fallback);
		}
		userRepository.save(row);
		return personalProvider();
	}

	@Transactional
	public PersonalProviderResponse deletePersonal() {
		UUID userId = currentUser.requireUserId();
		userRepository.findById(userId).ifPresent(userRepository::delete);
		userRepository.flush();
		return personalProvider();
	}

	public ProviderTestResponse testPersonal(ProviderDraftRequest draft) {
		UUID userId = currentUser.requireUserId();
		ProviderConfig saved = userRepository.findById(userId).map(r -> buildPersonalConfig(userId, r)).orElse(null);
		return runTest(draftConfig(Source.PERSONAL, draft, saved), healthScope(Source.PERSONAL, userId));
	}

	public ModelListResponse personalModels(ProviderDraftRequest draft) {
		UUID userId = currentUser.requireUserId();
		ProviderConfig saved = userRepository.findById(userId).map(r -> buildPersonalConfig(userId, r)).orElse(null);
		return runList(draftConfig(Source.PERSONAL, draft, saved));
	}

	/** Tests the provider the signed-in user is currently routed to (personal or system). */
	public ProviderTestResponse testSelected() {
		UUID userId = currentUser.requireUserId();
		Selection selection = selection(userId);
		if (selection.config() == null) {
			return new ProviderTestResponse(false, "NOT_CONFIGURED", selection.problem(), null, null, null, List.of());
		}
		return runTest(selection.config(), healthScope(selection.source(), selection.source() == Source.PERSONAL ? userId : null));
	}

	/* ---------- connection tests ---------- */

	private ProviderTestResponse runTest(ProviderConfig config, String scope) {
		if (config == null) {
			return new ProviderTestResponse(false, "NOT_CONFIGURED", "Choose a provider type first.", null, null, null, List.of());
		}
		// A connection test is an outbound request made on the account's behalf: it counts against the same budget.
		limiter.acquireForRequest(currentUser.requireUserId());
		try {
			urlValidator.validate(config.baseUrl());
			if (config.type().requiresApiKey() && !config.hasApiKey()) {
				throw new LlmException(LlmException.Failure.NOT_CONFIGURED, "This provider needs an API key.");
			}
			LlmClient client = clientFor(config);
			List<ModelInfo> models = client.listModels(config);
			List<ModelOption> options = models.stream().map(AiSettingsService::toOption).toList();
			if (!config.hasModel()) {
				health.markReady(config, scope);
				return new ProviderTestResponse(true, "READY",
						"Connected. " + options.size() + " model(s) available. Choose one to finish the setup.",
						config.type().name(), null, null, options);
			}
			LlmResponse response = client.generate(config, new LlmRequest("Reply with the single word OK.",
					List.of(LlmMessage.user("Say OK.")), false, null, null));
			health.markReady(config, scope);
			return new ProviderTestResponse(true, "READY", "Connected. The model answered in " + response.latencyMillis() + " ms.",
					config.type().name(), config.model(), response.latencyMillis(), options);
		}
		catch (LlmException e) {
			health.markFailed(config, scope, e);
			return new ProviderTestResponse(false, stateFor(e), e.getMessage(), config.type().name(), config.model(), null, List.of());
		}
	}

	private ModelListResponse runList(ProviderConfig config) {
		if (config == null) {
			return new ModelListResponse(false, "Choose a provider type first.", List.of());
		}
		limiter.acquireForRequest(currentUser.requireUserId());
		try {
			urlValidator.validate(config.baseUrl());
			if (config.type().requiresApiKey() && !config.hasApiKey()) {
				throw new LlmException(LlmException.Failure.NOT_CONFIGURED, "This provider needs an API key.");
			}
			List<ModelOption> options = clientFor(config).listModels(config).stream().map(AiSettingsService::toOption).toList();
			return new ModelListResponse(true, options.size() + " model(s) found.", options);
		}
		catch (LlmException e) {
			return new ModelListResponse(false, e.getMessage(), List.of());
		}
	}

	private static String stateFor(LlmException e) {
		return e.failure() == LlmException.Failure.NOT_CONFIGURED ? "NOT_CONFIGURED" : "UNAVAILABLE";
	}

	private static ModelOption toOption(ModelInfo m) {
		return new ModelOption(m.id(), m.displayName(), m.supportsGeneration());
	}

	/* ---------- helpers ---------- */

	/** Merges a draft over the saved configuration; blank draft fields keep the saved value. Never stored. */
	private ProviderConfig draftConfig(Source source, ProviderDraftRequest draft, ProviderConfig saved) {
		if (draft == null) {
			return saved;
		}
		ProviderType type = draft.providerType() != null && !draft.providerType().isBlank()
				? parseType(draft.providerType()) : saved == null ? null : saved.type();
		if (type == null) {
			return null;
		}
		boolean sameType = saved != null && saved.type() == type;
		String baseUrl = draft.baseUrl() != null && !draft.baseUrl().isBlank() ? draft.baseUrl().trim()
				: sameType ? saved.baseUrl() : type.defaultBaseUrl();
		String model = draft.model() != null && !draft.model().isBlank() ? draft.model().trim()
				: sameType ? saved.model() : defaultModel(type);
		// A saved key is reused only when the draft keeps the address it was saved for. A new address needs a key typed for it:
		// the stored key must never be sent to a host the owner has just typed in.
		boolean sameAddress = sameType && saved != null && baseUrl.equals(saved.baseUrl());
		String key = draft.apiKey() != null && !draft.apiKey().isBlank() ? draft.apiKey().trim()
				: sameAddress ? saved.apiKey() : null;
		int timeout = draft.timeoutSeconds() != null ? draft.timeoutSeconds()
				: saved != null ? (int) saved.timeout().toSeconds() : properties.getTimeoutSeconds();
		return new ProviderConfig(source, type, type.protocol(), baseUrl, key, model, Duration.ofSeconds(timeout));
	}

	private User requireAdmin() {
		User user = currentUser.requireUser();
		if (!properties.isAdmin(user.getEmail())) {
			throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN_RESOURCE",
					"Only a platform administrator can change the system AI provider.");
		}
		return user;
	}

	private String validateUrl(String url) {
		try {
			return urlValidator.validate(url);
		}
		catch (LlmException e) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PROVIDER_URL", e.getMessage());
		}
	}

	private String encryptOrFail(String plain, String context) {
		if (!cipher.isAvailable()) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SECRET_STORAGE_UNAVAILABLE",
					"API keys cannot be stored because the server has no LIFESIMULATOR_SECRET_KEY configured.");
		}
		return cipher.encrypt(plain, context);
	}

	private static ProviderType parseType(String value) {
		try {
			return ProviderType.parse(value);
		}
		catch (IllegalArgumentException e) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PROVIDER_TYPE",
					"Provider type must be OPENROUTER, GEMINI, LM_STUDIO or OPENAI_COMPATIBLE.");
		}
	}

	private static ProviderType parseOr(String value, ProviderType fallback) {
		try {
			return ProviderType.parse(value);
		}
		catch (IllegalArgumentException e) {
			return fallback;
		}
	}

	static String personalContext(UUID userId) {
		return "personal:" + userId;
	}

	static String healthScope(Source source, UUID userId) {
		return source == Source.PERSONAL ? "personal:" + userId : "system";
	}

	static String defaultModel(ProviderType type) {
		return type == ProviderType.GEMINI ? DEFAULT_GEMINI_MODEL : "";
	}

	private static String orDefault(String value, String fallback) {
		return value == null || value.isBlank() ? fallback : value.trim();
	}

	private static String firstNonBlank(String a, String b) {
		return a != null && !a.isBlank() ? a : b;
	}

	private static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.trim();
	}
}
