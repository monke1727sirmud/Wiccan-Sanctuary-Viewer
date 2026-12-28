using UnityEngine;

namespace WiccanSanctuary
{
    /// <summary>
    /// Stage 1 Unity world placeholder: a moonlit ground plane and a soft
    /// point light, so the first Unity-as-a-library build has something
    /// visible to prove the embedding works. Real terrain, avatars and
    /// objects arrive with the world stage.
    /// </summary>
    public sealed class WorldBootstrap : MonoBehaviour
    {
        private void Start()
        {
            GameObject ground = GameObject.CreatePrimitive(PrimitiveType.Plane);
            ground.name = "SanctuaryGround";
            ground.transform.localScale = new Vector3(8f, 1f, 8f);

            GameObject moon = new GameObject("Moonlight");
            Light light = moon.AddComponent<Light>();
            light.type = LightType.Directional;
            light.color = new Color(0.75f, 0.8f, 1f);
            light.intensity = 0.9f;
            moon.transform.rotation = Quaternion.Euler(50f, -30f, 0f);

            Debug.Log(SanctuaryBridge.BuildWorldReadyMessage(Application.unityVersion));
        }

        /// <summary>Called from the Android shell through the bridge.</summary>
        public void OnBridgeMessage(string json)
        {
            string type = SanctuaryBridge.ReadMessageType(json);
            if (type == SanctuaryBridge.MessageWorldHide)
            {
                gameObject.SetActive(false);
            }
            else if (type == SanctuaryBridge.MessageWorldShowPlaceholder)
            {
                gameObject.SetActive(true);
            }
        }
    }
}
