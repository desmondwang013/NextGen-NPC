[中文](setup.zh.md)

# NextGen NPC: setup, step by step

<p>From a fresh install to your first talk with Amy. Parts 1 and 2 are for everyone. Then pick <a href="#en-online">Part 3A (online model)</a> or <a href="#en-local">Part 3B (local model)</a>.</p>
<h2>Part 1. Install</h2>
<ol>
<li>Subscribe to all three on the Steam Workshop: <a href="https://steamcommunity.com/sharedfiles/filedetails/?id=3619862853">ZombieBuddy</a>, <a href="https://steamcommunity.com/sharedfiles/filedetails/?id=3863417760">NextGen NPC Framework</a> and <a href="https://steamcommunity.com/sharedfiles/filedetails/?id=3863419240">NextGen NPC - Amy</a>.</li>
<li><b>Install ZombieBuddy once.</b> Subscribing is not enough: it also has to be added to the game's start. On Windows, the easy way is its installer: download <code>ZombieBuddyInstaller.exe</code> from the link on ZombieBuddy's Workshop page, run it, choose <b>Install or update ZombieBuddy</b>, then <b>Both (recommended)</b>. Close Steam when it asks. For macOS, Linux or a manual install, follow the steps on ZombieBuddy's page.</li>
<li>Start Project Zomboid (Build 42). A window named <b>ZombieBuddy Java Mod Approval</b> appears. Tick <b>Allow</b> on the <b>NextGen NPC Framework</b> row and press OK. Tick "Save decisions to disk" if you don't want to be asked at every start.
<img src="zombiebuddy-approval.jpg" alt="The ZombieBuddy approval window with the Allow box on the NextGen NPC Framework row">
<br><i>After each update of the mod, this window comes back once. Tick Allow again.</i></li>
<li>Turn on both mods, <b>NextGen NPC Framework</b> and <b>NextGen NPC - Amy</b>, in the main menu under Mods, and in your save's mod list. She works in new and old saves, single-player only.</li>
</ol>
<blockquote>If the approval window never shows and the top left of the screen doesn't say "ZombieBuddy loaded", step 2 didn't take. Run the installer again.</blockquote>
<blockquote>Adding her to a save you care about? Back it up first. After a mod update, restart Steam if the new version doesn't arrive.</blockquote>
<h2>Part 2. Choose her brain</h2>
<table><tr><th></th><th>Online model</th><th>Local model</th></tr>
<tr><td><b>Cost</b></td><td>Paid by use. Roughly 30 to 60 US cents an hour with the default model.</td><td>Free.</td></tr>
<tr><td><b>Speed</b></td><td>About 1 second per answer.</td><td>5 to 8 seconds on a strong graphics card.</td></tr>
<tr><td><b>Quality</b></td><td>Follows long plans, timetables and any language.</td><td>Simple orders work. Timetables and Chinese replies were missed in my tests.</td></tr>
<tr><td><b>You need</b></td><td>An account and an API key.</td><td>About 8 GB of free graphics memory on top of the game.</td></tr></table>
<p>If you're unsure, start online. Local models are experimental.</p>
<h2 id="en-online">Part 3A. Online model</h2>
<h3>With OpenRouter (the default)</h3>
<ol>
<li>Make an account at <a href="https://openrouter.ai">openrouter.ai</a> and add some credit.</li>
<li>Create an API key there (<a href="https://openrouter.ai/docs/api-reference/authentication">their instructions</a>) and copy it. Set a spending limit on the key if you can.</li>
<li>In the game: <b>Options &gt; Mods &gt; NextGen NPC</b>. Paste the key into <b>API key</b> and press Accept.</li>
<li>Load your save. That's all: the endpoint and model are already set for OpenRouter.</li>
</ol>
<h3>With another service</h3>
<p>Paste that service's key, press <b>Show advanced settings</b>, and fill in <b>Endpoint</b> and <b>Model</b>:</p>
<table><tr><th>Service</th><th>Endpoint</th><th>Model</th></tr>
<tr><td>Google Gemini</td><td><code>https://generativelanguage.googleapis.com/v1beta/openai</code></td><td><code>gemini-3-flash-preview</code></td></tr>
<tr><td>OpenAI</td><td><code>https://api.openai.com/v1</code></td><td><code>gpt-6-luna</code></td></tr>
<tr><td>DeepSeek</td><td><code>https://api.deepseek.com/v1</code></td><td><code>deepseek-flash</code></td></tr>
<tr><td>Claude</td><td><code>https://api.anthropic.com/v1</code></td><td><code>claude-haiku-5-5</code></td></tr></table>
<p>Clear <b>Backup model</b> too, unless you enter a second model of the same service: the default backup is an OpenRouter name. Voice input works directly with Gemini and OpenAI models. With DeepSeek or Claude, typing works, and voice needs a speech endpoint.</p>
<h2 id="en-local">Part 3B. Local model (experimental)</h2>
<p>Tested only in short runs with Ollama, on a laptop RTX 5080 (16 GB). No full playthrough yet.</p>
<h3>With Ollama</h3>
<ol>
<li>Install <a href="https://ollama.com">Ollama</a>.</li>
<li>Download a model. In a terminal: <code>ollama pull qwen3.5:9b</code> (the best in my tests, 6 to 7 GB of graphics memory). <code>gemma4:12b-it-qat</code> also works, at about 8 GB.</li>
<li><b>Set the context length to 32,000 tokens.</b> This is the step most people miss. She sends about 17,500 tokens with every message, and Ollama often starts at 4,096: then she never answers. Either move <b>Context length</b> in Ollama's settings to 32k, or set the environment variable <code>OLLAMA_CONTEXT_LENGTH=32768</code> and restart Ollama. (I tested the variable.)</li>
<li>In the game: <b>Options &gt; Mods &gt; NextGen NPC &gt; Show advanced settings</b>, then:
<table><tr><th>Setting</th><th>Value</th></tr>
<tr><td>API key</td><td>leave empty</td></tr>
<tr><td>Endpoint</td><td><code>http://localhost:11434/v1</code></td></tr>
<tr><td>Model</td><td><code>qwen3.5:9b</code> (exactly as <code>ollama list</code> shows it)</td></tr>
<tr><td>Backup model</td><td>leave empty</td></tr>
<tr><td>Reasoning effort</td><td>None</td></tr>
<tr><td>Reply time limit</td><td>60 seconds</td></tr></table></li>
<li>Make sure Ollama is running before you load your save. Her first answer is the slowest, because the model has to load.</li>
</ol>
<h3>With LM Studio</h3>
<p>The same idea: load a model with its context length set to 32,000, start LM Studio's local server, and use the endpoint <code>http://localhost:1234/v1</code> with the model name the server lists. I haven't tested LM Studio myself.</p>
<h3>With llama.cpp</h3>
<p>Start the server with one slot and enough context, for example <code>-c 32768 -np 1</code>. With several slots her requests (about 18,000 tokens each) push each other out of the cache. If a model refuses the Minimal reasoning effort, choose Low or None. This comes from a player's report; I haven't tested llama.cpp myself.</p>
<blockquote>Voice input needs a separate speech service with a local model. Typing always works.</blockquote>
<h2>Part 4. Meet her and talk</h2>
<ol>
<li>Load your save. A call for help comes in: she's trapped in a house marked on your map, with zombies outside. Clear them.</li>
<li>Press <b>G</b> (or Mouse 5) to open her chat bar, and type in your own language.</li>
<li>Hold <b>Caps Lock</b> (or Mouse 4) to talk with your microphone.</li>
<li>Press the <b>middle mouse button</b> (or the period key) on a thing or a spot to point at it. What you say next is about it: "search this", "wait there".</li>
</ol>
<blockquote>The menus follow the game's language (English or Simplified Chinese). She answers in the language you write in.</blockquote>
<h2>Part 5. The settings menu</h2>
<p><b>Options &gt; Mods &gt; NextGen NPC.</b> All keys can be changed.</p>
<table><tr><th>Setting</th><th>Default</th><th>What it does</th></tr><tr><td><b>API key</b></td><td>empty</td><td>Your key for the model service. It stays in <code>Zomboid/Lua/ModOptions.ini</code> on your PC. Not needed for a local model.</td></tr><tr><td><b>Her chat bar</b></td><td>G</td><td>Opens and shuts her chat bar.</td></tr><tr><td><b>Mouse 5 opens it too</b></td><td>on</td><td>The side mouse button does the same.</td></tr><tr><td><b>Middle mouse button points too</b></td><td>on</td><td>The mouse wheel button points at what the mouse is on.</td></tr><tr><td><b>Point at something</b></td><td>period key</td><td>Marks a thing or a spot. The next thing you say is about it.</td></tr><tr><td><b>She keeps living when you are far away</b></td><td>on</td><td>The area around her stays loaded when you leave, so she goes on with her day. Turn it off if your frame rate drops a lot; then she waits, frozen, until you are back.</td></tr><tr><td><b>New-line notice while shut</b></td><td>off</td><td>A small counter of her new lines while the chat bar is shut.</td></tr><tr><td><b>Talk instead of typing</b></td><td>Caps Lock</td><td>Hold, speak, let go. What you said is written down and sent to her.</td></tr><tr><td><b>Mouse button that talks too</b></td><td>Hold Mouse 4</td><td>A mouse button for the same.</td></tr><tr><td><b>How much she talks</b></td><td>Normal</td><td>Quiet, Normal or Chatty: how often she speaks up by herself.</td></tr><tr><td><b>How she fights</b></td><td>Passive</td><td>Passive: only zombies on her or on you. Active: also ones coming for her. Aggressive: any zombie she sees within 15 tiles.</td></tr><tr><td><b>Character card</b></td><td>empty</td><td>Empty uses the character mod you have on. Or the name of your own card in <code>Zomboid/Lua/llmnpc/cards/</code>.</td></tr></table>
<h3>Advanced settings</h3>
<table><tr><th>Setting</th><th>Default</th><th>What it does</th></tr><tr><td><b>Endpoint</b></td><td>OpenRouter</td><td>The address of the model service, or of a local server.</td></tr><tr><td><b>Model</b></td><td>google/gemini-3-flash-preview</td><td>The model's name at that endpoint.</td></tr><tr><td><b>Backup model</b></td><td>deepseek/deepseek-v4.1-flash</td><td>Asked when the model fails or is too slow. Same endpoint, same key. Empty for none.</td></tr><tr><td><b>Reasoning effort</b></td><td>Minimal</td><td>How long the model thinks first. Use None for local models.</td></tr><tr><td><b>Fastest provider first</b></td><td>on</td><td>OpenRouter only.</td></tr><tr><td><b>Check-in every (seconds)</b></td><td>25</td><td>How often she looks around and may speak when nothing is said. Higher saves tokens. 0: only when something happens.</td></tr><tr><td><b>Temperature</b></td><td>0.7</td><td>Higher gives more varied wording.</td></tr><tr><td><b>Reply time limit (seconds)</b></td><td>15</td><td>How long to wait for the model. Use 60 for local models.</td></tr><tr><td><b>Speech endpoint, model and key</b></td><td>empty</td><td>Only for voice input when your model can't listen (DeepSeek, Claude, local models).</td></tr></table>
<blockquote>The three options marked "developers" are for testing. Leave them off.</blockquote>
<h2>Part 6. If something goes wrong</h2>
<table><tr><th>What you see</th><th>What to do</th></tr>
<tr><td>No approval window, no call for help</td><td>ZombieBuddy isn't installed into the game's start. Redo Part 1, step 2.</td></tr>
<tr><td>The mod's Allow box was not ticked</td><td>Hold Shift while the game loads to bring the window back, then tick Allow.</td></tr>
<tr><td>ZombieBuddy shows the mod as "unsigned"</td><td>That is expected: the mod is not signed. Tick Allow as in step 1.</td></tr>
<tr><td>"can't start", asking for an API key</td><td>Paste your key under Options &gt; Mods &gt; NextGen NPC, press Accept, and load the save again.</td></tr>
<tr><td>She never answers (online)</td><td>Check the key, the credit on your account, and that Endpoint and Model match the same service.</td></tr>
<tr><td>She never answers (local)</td><td>The context length is almost always the cause. Set it to 32,000 and restart the model server.</td></tr>
<tr><td>Answers are very slow (local)</td><td>Set Reasoning effort to None and the time limit to 60.</td></tr>
<tr><td>Other mods' tick boxes switched off</td><td>A bug fixed on December 27. Update the Framework and tick them again.</td></tr>
<tr><td>The frame rate drops when you are far from her</td><td>Turn off "She keeps living when you are far away".</td></tr></table>
<p>Still stuck? Leave a comment on the Workshop page with what you see. <b>Never paste your API key.</b></p>
